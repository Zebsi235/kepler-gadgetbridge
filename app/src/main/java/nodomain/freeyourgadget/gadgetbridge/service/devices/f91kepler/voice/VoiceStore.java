package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import androidx.annotation.Keep;

import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoicePolicy.*;

public final class VoiceStore {
    private static final String KEY = "f91_voice_private";
    private static final Map<String, VoiceStore> stores = new ConcurrentHashMap<>();
    private final String alias;
    private final SharedPreferences prefs;
    private final Gson gson = new Gson();
    private final List<Entry> temporary = new ArrayList<>();
    final CopyOnWriteArraySet<Runnable> listeners = new CopyOnWriteArraySet<>();
    volatile long revision;
    volatile boolean supported;
    volatile String status = "Connect the watch";
    private State state;

    @Keep static final class State {
        boolean enabled, german;
        boolean trial = true;
        int days = 7, sim = -1;
        String route = "Offline";
        EnumSet<Action> allowed = EnumSet.range(Action.RING,Action.BATTERY);
        Map<String,String> contacts = new HashMap<>();
        Map<String,Action> en = new HashMap<>(), de = new HashMap<>();
        List<Entry> history = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Map<String,Action> phrases() { return german ? de : en; }
    }

    @Keep static final class Entry {
        String id = UUID.randomUUID().toString();
        long time = System.currentTimeMillis();
        String speech = "", understood = "", result = "", route = "Offline", language;
        boolean trial;
        int sent;
        boolean failed;
        Entry(State settings) {
            trial = settings.trial;
            language = settings.german ? "DE" : "EN";
        }
    }

    public static boolean hasVoice(String address) {
        return stores.containsKey(address) || GBApplication.getDeviceSpecificSharedPrefs(address).contains(KEY);
    }

    public static VoiceStore get(String address) {
        return stores.computeIfAbsent(address, VoiceStore::new);
    }

    private VoiceStore(String address) {
        alias = "kepler.voice." + address;
        prefs = GBApplication.getDeviceSpecificSharedPrefs(address);
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey existing = (SecretKey) ks.getKey(alias,null);
        if (existing != null || !create) return existing;
        KeyGenerator gen = KeyGenerator.getInstance("AES","AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return gen.generateKey();
    }

    private State data() {
        if (state == null) {
            String encoded = prefs.getString(KEY,null);
            if (encoded == null) return state = new State();
            try {
                byte[] blob = Base64.decode(encoded,Base64.NO_WRAP);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,blob,0,12));
                state = gson.fromJson(new String(cipher.doFinal(blob,12,blob.length-12), StandardCharsets.UTF_8),State.class);
            } catch (Exception failure) {
                throw new Blocked("Private storage unavailable");
            }
        }
        return state;
    }

    private void save() {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key(true));
            byte[] encrypted = cipher.doFinal(gson.toJson(data()).getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[12+encrypted.length];
            System.arraycopy(cipher.getIV(),0,blob,0,12);
            System.arraycopy(encrypted,0,blob,12,encrypted.length);
            if (!prefs.edit().putString(KEY, Base64.encodeToString(blob,Base64.NO_WRAP)).commit())
                throw new IllegalStateException();
        } catch (Exception failure) {
            revision++;
            state = null;
            throw new Blocked("Private storage unavailable");
        }
        changed();
    }

    public boolean visible(boolean connected) {
        return supported || (!connected && prefs.getBoolean("f91_voice_known",false));
    }

    boolean needsRevoke() { return prefs.getBoolean("f91_voice_revoke",false); }
    void revoked() { prefs.edit().remove("f91_voice_revoke").apply(); }

    void markSupported() {
        supported = true;
        prefs.edit().putBoolean("f91_voice_known",true).apply();
    }
    void changed() { listeners.forEach(Runnable::run); }

    synchronized State snapshot() {
        State s = data();
        if (s.history.removeIf(e -> expired(s,e))) save();
        State copy = gson.fromJson(gson.toJson(s),State.class);
        if (s.days == 0) copy.history.addAll(temporary);
        return copy;
    }

    private boolean expired(State s, Entry e) {
        return s.days == 0 || System.currentTimeMillis() - e.time > s.days * 86400000L;
    }

    synchronized void configure(Consumer<State> edit) {
        State next = snapshot();
        edit.accept(next);
        if (next.days != data().days) {
            temporary.clear();
            if (data().days == 0) next.history.clear();
        }
        next.history.removeIf(e -> expired(next,e));
        revision++;
        if (data().enabled && !next.enabled) prefs.edit().putBoolean("f91_voice_revoke",true).apply();
        state = next;
        save();
    }

    synchronized void clearTemporary() { temporary.clear(); }

    synchronized void append(Entry entry) {
        List<Entry> list = data().days == 0 ? temporary : data().history;
        list.add(entry);
        while (list.size() > 200) list.remove(0);
        if (list == temporary) changed(); else save();
    }

    synchronized void record(String id, String message) {
        for (Entry entry : data().days == 0 ? temporary : data().history) {
            if (entry.id.equals(id) && entry.sent == 0 && !entry.failed) {
                update(id,message);
                return;
            }
        }
    }

    private synchronized void update(String id, String message) {
        for (Entry entry : data().days == 0 ? temporary : data().history) {
            if (entry.id.equals(id)) {
                entry.result = message;
                if (data().days == 0) changed(); else save();
                return;
            }
        }
    }

    synchronized void carrier(String id, boolean sent, int part, int count, boolean ok) {
        if (count < 1 || count > 3 || part < 0 || part >= count) return;
        for (Entry entry : data().days == 0 ? temporary : data().history) {
            if (!entry.id.equals(id) || entry.trial) continue;
            // The immutable delivery intent cannot carry an authenticated status PDU.
            // A successful delivery broadcast alone is insufficient to say delivered.
            if (!sent) return;
            entry.failed |= !ok;
            entry.sent |= 1 << part;
            int all = (1 << count) - 1;
            String result = (entry.understood.startsWith("Pause music then ") ? "Pause requested. " : "")
                    + (entry.failed ? "SMS failed or incomplete" : entry.sent != all ? "Submitted · status pending"
                    : "Sent to carrier · delivery unknown");
            update(id,result);
            break;
        }
    }

    synchronized void delete(String id) {
        temporary.removeIf(e -> id == null || id.equals(e.id));
        data().history.removeIf(e -> id == null || id.equals(e.id));
        save();
    }

    synchronized void note(String text) {
        data().notes.add(text);
        save();
    }

    public static void forget(String address) {
        VoiceStore store = get(address);
        synchronized (store) {
            store.revision++;
            store.supported = false;
            store.temporary.clear();
            store.state = new State();
            store.prefs.edit().remove(KEY).remove("f91_voice_known").remove("f91_voice_revoke").commit();
            try {
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                ks.deleteEntry(store.alias);
            } catch (Exception ignored) { /* ciphertext already removed */ }
            store.changed();
        }
    }
}
