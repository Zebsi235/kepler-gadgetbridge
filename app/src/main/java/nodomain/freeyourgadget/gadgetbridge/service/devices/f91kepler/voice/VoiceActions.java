package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.camera2.*;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.telephony.*;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import java.util.ArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec;
import nodomain.freeyourgadget.gadgetbridge.model.weather.Weather;
import nodomain.freeyourgadget.gadgetbridge.util.CompanionDeviceUtil;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoicePolicy.*;

final class VoiceActions implements VoicePolicy.Executor {
    private final Context context;
    private final String address;
    private final VoiceStore.State settings;
    private final VoiceStore.Entry entry;
    private final BooleanSupplier active;
    private final Consumer<Action> controls;
    private final boolean lockedAtArm;
    private String camera;
    private SmsManager sms;
    private ArrayList<String> parts;

    VoiceActions(Context c, String address, VoiceStore.State settings, VoiceStore.Entry entry,
                 BooleanSupplier active, Consumer<Action> controls, boolean lockedAtArm) {
        this.context = c;
        this.address = address;
        this.settings = settings;
        this.entry = entry;
        this.active = active;
        this.controls = controls;
        this.lockedAtArm = lockedAtArm;
    }

    @Override public boolean valid() { return active.getAsBoolean(); }
    @Override public boolean locked() { return lockedAtArm || isLocked(context); }
    static boolean isLocked(Context context) {
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        return keyguard == null || keyguard.isDeviceLocked() || keyguard.isKeyguardLocked();
    }

    private void permission(String name) {
        if (context.checkSelfPermission(name) != PackageManager.PERMISSION_GRANTED) throw new Blocked("Permission needed");
    }

    @Override public void preflight(Plan p) {
        switch (p.action()) {
            case SMS -> {
                permission(Manifest.permission.SEND_SMS);
                permission(Manifest.permission.READ_PHONE_STATE);
                String phone = settings.contacts.get(p.recipient());
                if (phone == null || !phone.matches("\\+[1-9][0-9]{9,14}") || PhoneNumberUtils.isEmergencyNumber(phone)
                        || !context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY))
                    throw new Blocked("SMS unavailable");
                SubscriptionManager subscriptions = context.getSystemService(SubscriptionManager.class);
                if (settings.sim < 0 || subscriptions == null || subscriptions.getActiveSubscriptionInfo(settings.sim) == null)
                    throw new Blocked("Select an active SIM");
                sms = SmsManager.getSmsManagerForSubscriptionId(settings.sim);
                parts = sms.divideMessage(p.argument());
                if (parts.isEmpty() || parts.size() > 3) throw new Blocked("Message too long");
            }
            case RING -> {
                if (Build.VERSION.SDK_INT >= 29 && CompanionDeviceUtil.getCompanionAssociations(context).isEmpty())
                    throw new Blocked("Set up companion pairing");
            }
            case TIMER -> {
                if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) throw new Blocked("Enable notifications");
            }
            case TORCH, DARK -> {
                permission(Manifest.permission.CAMERA);
                CameraManager manager = context.getSystemService(CameraManager.class);
                try {
                    for (String id : manager.getCameraIdList()) {
                        if (Boolean.TRUE.equals(manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                            camera = id;
                            return;
                        }
                    }
                } catch (CameraAccessException ignored) { }
                throw new Blocked("Flashlight unavailable");
            }
            case VOLUME -> {
                if (Integer.parseInt(p.argument()) > 60 || context.getSystemService(AudioManager.class).isVolumeFixed())
                    throw new Blocked("Volume limit 60%");
            }
            default -> { }
        }
    }

    @Override public Outcome perform(Plan p) {
        switch (p.action()) {
            case RING, STOP, PLAY, PAUSE, NEXT -> {
                java.util.concurrent.FutureTask<Boolean> command = new java.util.concurrent.FutureTask<>(() -> {
                    if (!valid()) return false;
                    controls.accept(p.action());
                    return true;
                });
                handler.post(command);
                try {
                    if (!command.get(1500,java.util.concurrent.TimeUnit.MILLISECONDS)) throw new Blocked("Cancelled");
                } catch (java.util.concurrent.ExecutionException | InterruptedException | java.util.concurrent.TimeoutException e) {
                    command.cancel(false);
                    return new Outcome(3,"Outcome unknown");
                }
                return new Outcome(1,"Requested");
            }
            case ANSWER -> { return new Outcome(0,p.argument()); }
            case BATTERY -> {
                BatteryManager battery = context.getSystemService(BatteryManager.class);
                int level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (level < 0 || level > 100) throw new Blocked("Battery unavailable");
                return new Outcome(0,level + "%" + (battery.isCharging() ? " charging" : ""));
            }
            case WEATHER -> {
                WeatherSpec w = Weather.getWeatherSpec();
                long age = w == null ? -1 : (System.currentTimeMillis()/1000 - w.getTimestamp());
                if (age < 0 || age > 10800 || w.getCurrentTemp() <= 0) throw new Blocked("No recent weather");
                return new Outcome(0,(w.getCurrentTemp()-273) + " °C · " + age/60 + " min ago");
            }
            case NOTE, TODO -> {
                VoiceStore.get(address).note(p.describe());
                return new Outcome(0,"Saved");
            }
            case TIMER -> {
                PendingIntent alarm = callback("timer",0,1);
                context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        SystemClock.elapsedRealtime() + Integer.parseInt(p.argument()) * 1000L,alarm);
                return new Outcome(0,"Timer set (approximate)");
            }
            case VOLUME -> {
                AudioManager audio = context.getSystemService(AudioManager.class);
                int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int level = Math.round(max * Integer.parseInt(p.argument()) / 100f);
                audio.setStreamVolume(AudioManager.STREAM_MUSIC,level,0);
                return new Outcome(0,"Volume " + Math.round(100f * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max) + "%");
            }
            case TORCH, DARK -> {
                boolean on = p.action() == Action.TORCH;
                CameraManager manager = context.getSystemService(CameraManager.class);
                try {
                    manager.setTorchMode(camera,on);
                    scheduleOff(manager,camera,on);
                    return new Outcome(1,"Requested");
                } catch (CameraAccessException e) { throw new Blocked("Camera busy"); }
            }
            case SMS -> {
                ArrayList<PendingIntent> sent = new ArrayList<>(), delivered = new ArrayList<>();
                for (int i = 0; i < parts.size(); ++i) {
                    sent.add(callback("sent",i,parts.size()));
                    delivered.add(callback("delivered",i,parts.size()));
                }
                if (!valid() || locked()) throw new Blocked("Cancelled");
                sms.sendMultipartTextMessage(settings.contacts.get(p.recipient()),null,parts,sent,delivered);
                return new Outcome(1,"Submitted · delivery unknown");
            }
        }
        throw new Blocked("Unavailable");
    }

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Runnable off;
    private static synchronized void scheduleOff(CameraManager manager, String id, boolean on) {
        if (off != null) handler.removeCallbacks(off);
        if (!on) return;
        off = () -> {
            try { manager.setTorchMode(id,false); }
            catch (CameraAccessException | RuntimeException ignored) { }
        };
        handler.postDelayed(off,30000);
    }

    private PendingIntent callback(String kind, int part, int count) {
        Intent intent = new Intent(context,VoiceReceiver.class)
                .setData(Uri.parse("kepler-voice://" + kind + "/" + entry.id + "/" + part))
                .putExtra("address",address).putExtra("count",count);
        return PendingIntent.getBroadcast(context,0,intent,PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
    }
}
