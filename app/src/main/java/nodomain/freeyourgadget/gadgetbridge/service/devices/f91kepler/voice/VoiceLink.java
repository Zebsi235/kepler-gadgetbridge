package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.content.Context;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceStream.*;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoicePolicy.*;

/** One instance per connection. Only this worker owns decoder state. */
public final class VoiceLink implements AutoCloseable {
    private static final AtomicReference<VoiceLink> active = new AtomicReference<>();
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private final AtomicInteger queued = new AtomicInteger();
    private final HashSet<Integer> seen = new HashSet<>();
    private final VoiceSpeech speech = new VoiceSpeech();
    private final AbstractBTLESingleDeviceSupport support;
    private final Context context;
    private final String address;
    private final VoiceStore store;
    private final BooleanSupplier busy;
    private final Consumer<Action> controls;
    private final BluetoothDevice peer;
    private volatile boolean closed, owner, cancelled;
    private boolean enrolling, fast, received, lockedAtArm;
    private final AtomicInteger cancelGeneration = new AtomicInteger();
    private ScheduledFuture<?> watchdog;
    private VoiceStream stream;
    private VoiceStore.State settings;
    private long revision, deadline;

    public VoiceLink(AbstractBTLESingleDeviceSupport support, BluetoothDevice peer,
                     BooleanSupplier busy, Consumer<String> control) {
        this.support = support;
        this.context = support.getContext().getApplicationContext();
        this.address = support.getDevice().getAddress();
        this.peer = peer;
        this.busy = busy;
        this.controls = action -> control.accept(action.name());
        store = VoiceStore.get(address);
        worker.setRemoveOnCancelPolicy(true);
    }

    private boolean bonded() {
        return !closed && support.getDevice().isInitialized() && peer.getBondState() == BluetoothDevice.BOND_BONDED;
    }

    private TransactionBuilder transaction() {
        return support.createTransactionBuilder("Kepler Voice").run(gatt -> !closed && peer.equals(gatt.getDevice()));
    }

    private void status(String message) {
        if (closed) return;
        store.status = message;
        store.changed();
    }

    private synchronized void post(Runnable work) {
        if (closed) return;
        worker.execute(() -> {
            try { work.run(); }
            catch (Exception | LinkageError error) {
                cancel(7);
                status("Unavailable · check pairing and speech pack");
            }
        });
    }

    public void readBack(UUID uuid, byte[] data, boolean success, int mtu) {
        post(() -> {
            if (CAPS.equals(uuid)) {
                if (!success || !supported(data,mtu) || !bonded()) return;
                if (store.snapshot().enabled) transaction().read(OWNER).queue();
                else {
                    showVoice();
                    status("Open Voice pairing in watch Settings, then enable here");
                }
            } else if (OWNER.equals(uuid)) {
                owner = success && bonded() && Arrays.equals(data,new byte[]{1,1});
                if (!owner || !(enrolling || store.snapshot().enabled)) {
                    owner = enrolling = false;
                    if (store.snapshot().enabled) {
                        VoiceStore.forget(address);
                        showVoice();
                    }
                    status("Compare pairing numbers and try again");
                    return;
                }
                if (enrolling) store.configure(s -> { s.enabled = true; s.trial = true; });
                enrolling = false;
                showVoice();
                prepare();
            }
        });
    }

    private void showVoice() {
        if (closed) return;
        store.supported = true;
        support.getDevice().sendDeviceUpdateIntent(context);
    }

    private void prepare() {
        status("Preparing offline speech…");
        try {
            speech.load(context,store.snapshot().german);
            if (!bonded() || !owner || !store.snapshot().enabled) return;
            transaction().notify(EVENT,true).notify(AUDIO,true).run(() -> status("Ready")).queue();
        } catch (Exception | LinkageError unavailable) {
            status("Offline speech pack unavailable");
        }
    }

    public void configure(String operation) {
        cancelGeneration.incrementAndGet();
        cancelled = true;
        post(() -> {
            cancel(1);
            if (!store.supported || !bonded()) return;
            if ("f91_voice_enable".equals(operation)) {
                if (owner || enrolling) return;
                enrolling = true;
                status("Waiting for secure pairing…");
                transaction().write(OWNER,(byte)1,(byte)1).read(OWNER).queue();
                worker.schedule(() -> {
                    if (enrolling) { enrolling = false; status("Pairing timed out"); }
                },30,TimeUnit.SECONDS);
            } else if ("f91_voice_disable".equals(operation)) {
                enrolling = owner = false;
                speech.close();
                transaction().notify(AUDIO,false).notify(EVENT,false).queue();
                transaction().write(OWNER,(byte)1,(byte)0).queue();
                status("Off");
            } else if (owner && store.snapshot().enabled) prepare();
        });
    }

    public void failure() {
        cancelGeneration.incrementAndGet();
        cancelled = true;
        post(() -> {
            enrolling = false;
            cancel(2);
            status("Watch refused · check pairing");
        });
    }

    public void packet(UUID uuid, byte[] bytes) {
        if (closed || !owner) return;
        if (bytes == null || bytes.length > 172 || queued.get() >= 32) {
            interrupt();
            return;
        }
        final long policy = store.revision;
        final boolean locked = EVENT.equals(uuid) && bytes.length > 1 && bytes[1] == ARM && VoiceActions.isLocked(context);
        if (EVENT.equals(uuid) && bytes.length > 1 && bytes[1] == CANCEL) {
            cancelGeneration.incrementAndGet();
            cancelled = true;
        }
        final int generation = cancelGeneration.get();
        long arrival = SystemClock.elapsedRealtime();
        byte[] copy = bytes.clone();
        queued.incrementAndGet();
        post(() -> {
            try { handle(uuid,copy,arrival,policy,generation,locked); }
            catch (Exception | LinkageError invalid) { cancel(7); }
            finally {
                Arrays.fill(copy,(byte)0);
                queued.decrementAndGet();
            }
        });
    }

    public void interrupt() {
        cancelGeneration.incrementAndGet();
        cancelled = true;
        post(() -> cancel(3));
    }

    private void handle(UUID uuid, byte[] data, long arrival, long policy, int generation, boolean locked) throws Exception {
        if (!bonded() || !owner) { cancel(2); return; }
        if (EVENT.equals(uuid) && data.length >= 2 && data[1] == ARM) {
            int id = arm(data);
            if (stream != null) { cancel(7); return; }
            if (seen.size() >= 65536 || !seen.add(id) || busy.getAsBoolean()
                    || SystemClock.elapsedRealtime() > arrival + 1500 || !active.compareAndSet(null,this)) {
                transaction().write(COMMAND,command(id,2,3)).queue();
                return;
            }
            stream = new VoiceStream(id);
            cancelled = received = false;
            deadline = arrival + 2000;
            revision = policy;
            lockedAtArm = locked;
            if (generation != cancelGeneration.get()) { cancel(1); return; }
            settings = store.snapshot();
            if (!valid()) { cancel(1); return; }
            speech.start(settings.german);
            fast = true;
            transaction().requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    .write(COMMAND,command(id,1,settings.trial ? 0 : 1)).queue();
            timeout();
            return;
        }
        if (stream == null) return;
        if (!valid() || received) { cancel(1); return; }
        if (EVENT.equals(uuid) && data.length > 1 && data[1] == END) lockedAtArm |= VoiceActions.isLocked(context);
        if (EVENT.equals(uuid)) {
            if (data.length == 7 && data[1] == CANCEL) { cancel(0); return; }
            stream.event(data,arrival);
            deadline = stream.drainUntil == 0 ? arrival + 8500 : stream.drainUntil;
            timeout();
        } else {
            speech.feed(stream.audio(data,arrival));
        }
        if (!stream.complete()) return;
        received = true;
        deadline = arrival + 9000;
        timeout();
        VoiceStream acknowledged = stream;
        transaction().write(COMMAND,command(stream.id,5,stream.frames))
                .run(() -> post(() -> { if (acknowledged == stream) interpret(); })).queue();
        balance();
    }

    private void timeout() {
        if (watchdog != null) watchdog.cancel(false);
        watchdog = worker.schedule(() -> cancel(6),Math.max(1,deadline-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
    }

    private boolean valid() {
        return !cancelled && owner && bonded() && settings.enabled && revision == store.revision
                && SystemClock.elapsedRealtime() <= deadline && !busy.getAsBoolean();
    }

    private void interpret() {
        if (!valid()) { cancel(1); return; }
        VoiceStore.Entry entry = new VoiceStore.Entry(settings);
        VoiceActions executor = new VoiceActions(context,address,settings,entry,this::valid,controls,lockedAtArm);
        Outcome outcome;
        boolean staged = false;
        try {
            VoiceSpeech.Final transcript = speech.finish(stream.total,stream.limit);
            entry.speech = transcript.words();
            if (transcript.cut()) throw new Blocked("Cut short");
            List<Plan> plans = match(entry.speech,transcript.confidence(),settings.german,settings.phrases(),settings.contacts);
            if (plans == null && !settings.route.equals("Offline")) {
                if (executor.locked() || !valid()) throw new Blocked("Locked or cancelled");
                entry.route = settings.route;
                plans = VoiceProvider.plan(context,settings,entry.speech,deadline,() -> valid() && !executor.locked());
            }
            if (plans == null) throw new Blocked("No phrase");
            entry.understood = describe(plans);
            if (!settings.trial) {
                synchronized (store) {
                    if (!valid()) throw new Blocked("Cancelled");
                    entry.result = "Outcome unknown";
                    store.append(entry);
                    staged = true;
                }
            }
            outcome = dispatch(plans,settings.allowed,settings.trial,executor);
        } catch (Blocked blocked) {
            outcome = Outcome.blocked(blocked.getMessage());
        } catch (RuntimeException error) {
            outcome = new Outcome(2,"Unavailable");
        }
        synchronized (store) {
            if (staged) store.record(entry.id,outcome.message());
            else if (store.revision == revision) {
                entry.result = outcome.message();
                store.append(entry);
            }
        }
        if (!closed && owner) {
            String preview = switch (outcome.status()) {
                case 4 -> "Trial";
                case 1 -> "Requested";
                case 0 -> executor.locked() ? "Done" : outcome.message();
                case 3 -> "Unknown";
                case 5 -> "Blocked";
                default -> "Try again";
            };
            if (preview.length() > 24) preview = preview.substring(0,preview.offsetByCodePoints(0,12));
            transaction().write(COMMAND,result(stream.id,outcome.status(),preview)).queue();
        }
        cancel(0);
    }

    private void balance() {
        if (fast && !closed) transaction().requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED).queue();
        fast = false;
    }

    private void cancel(int reason) {
        if (watchdog != null) watchdog.cancel(false);
        try {
            if (stream != null && !closed && reason != 0)
                transaction().write(COMMAND,command(stream.id,2,reason)).queue();
            balance();
        } finally {
            stream = null;
            settings = null;
            active.compareAndSet(this,null);
            speech.reset();
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = cancelled = true;
        store.supported = false;
        store.status = "Disconnected";
        store.clearTemporary();
        store.changed();
        worker.execute(() -> { cancel(0); speech.close(); });
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        worker.shutdown();
    }
}
