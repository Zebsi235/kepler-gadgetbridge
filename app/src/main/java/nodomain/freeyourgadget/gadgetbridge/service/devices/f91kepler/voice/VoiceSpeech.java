package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import android.content.Context;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import java.io.*;
import java.util.Arrays;
import java.util.List;
import com.google.gson.GsonBuilder;

import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoicePolicy.Blocked;

/** Only verified offline Vosk packs. No microphone, file recording or partial dispatch. */
final class VoiceSpeech implements AutoCloseable {
    private Model model;
    private Recognizer recognizer;
    private final StringBuilder words = new StringBuilder();
    private double confidence;
    private double lastWord;
    private int clipped;
    private final VoiceTail tail = new VoiceTail();
    private boolean german;

    void load(Context context, boolean de) throws IOException {
        if (model != null && german == de) return;
        close();
        LibVosk.setLogLevel(LogLevel.WARNINGS);
        String pack = de ? "vosk-model-small-de-0.15" : "vosk-model-small-en-us-0.15";
        File target = install(context,pack);
        model = new Model(target.getAbsolutePath());
        german = de;
    }

    private static synchronized File install(Context context, String pack) throws IOException {
        File target = new File(context.getNoBackupFilesDir(),pack);
        if (!target.isDirectory()) {
            File tmp = new File(context.getNoBackupFilesDir(),pack + ".tmp");
            copy(context, "kepler/" + pack, tmp);
            if (!tmp.renameTo(target)) throw new IOException();
        }
        return target;
    }

    private static void copy(Context c, String path, File to) throws IOException {
        String[] children = c.getAssets().list(path);
        if (children == null) throw new IOException();
        if (children.length != 0) {
            if (!to.isDirectory() && !to.mkdirs()) throw new IOException();
            for (String child : children) copy(c,path + "/" + child,new File(to,child));
        } else {
            try (InputStream in = c.getAssets().open(path); OutputStream out = new FileOutputStream(to)) {
                byte[] buffer = new byte[32768];
                for (int n; (n = in.read(buffer)) != -1;) out.write(buffer,0,n);
            }
        }
    }

    void start(boolean de, List<String> vocabulary) throws IOException {
        if (model == null || de != german) throw new Blocked("Speech unavailable");
        reset();
        recognizer = vocabulary.isEmpty() ? new Recognizer(model,16000f)
                : new Recognizer(model,16000f,new GsonBuilder().disableHtmlEscaping().create().toJson(vocabulary));
        recognizer.setWords(true);
    }

    void feed(short[] samples) {
        try {
            tail.accept(samples);
            for (short s : samples) if (s >= 32760 || s <= -32760) clipped++;
            if (recognizer.acceptWaveForm(samples,samples.length)) collect(recognizer.getResult());
        } finally {
            Arrays.fill(samples,(short) 0);
        }
    }

    private void collect(String json) {
        JsonObject result = JsonParser.parseString(json).getAsJsonObject();
        String text = result.get("text").getAsString().trim();
        if (text.isEmpty()) return;
        if (words.length() > 0) words.append(' ');
        words.append(text);
        if (!result.has("result") || result.getAsJsonArray("result").size() == 0) confidence = 0;
        else for (var item : result.getAsJsonArray("result")) {
            JsonObject word = item.getAsJsonObject();
            confidence = Math.min(confidence, word.has("conf") ? word.get("conf").getAsDouble() : 0);
            lastWord = word.get("end").getAsDouble();
        }
    }

    record Final(String words, double confidence, boolean cut) { }

    Final finish(int samples, boolean limit) {
        try {
            collect(recognizer.getFinalResult());
            return new Final(words.toString(), clipped > samples / 100 ? 0 : confidence,
                    samples < 4800 || tail.incomplete(lastWord,limit));
        } finally {
            reset();
        }
    }

    void reset() {
        if (recognizer != null) recognizer.close();
        recognizer = null;
        words.setLength(0);
        confidence = 1;
        lastWord = 0;
        clipped = 0;
        tail.reset();
    }

    @Override public void close() {
        reset();
        if (model != null) model.close();
        model = null;
    }
}
