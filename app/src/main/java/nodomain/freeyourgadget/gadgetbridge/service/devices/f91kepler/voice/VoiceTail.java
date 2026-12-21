package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

/** Conservative tail guard for both stop gestures. Calibrate on cased recordings. */
final class VoiceTail {
    private int samples, activeUntil, peak;

    void accept(short[] pcm) {
        long energy = 0;
        for (int sample : pcm) energy += sample * sample;
        samples += pcm.length;
        int rms = (int) Math.sqrt((double)energy / pcm.length);
        peak = Math.max(peak,rms);
        if (rms > Math.max(100,peak / 12)) activeUntil = samples;
    }

    boolean incomplete(double lastWord, boolean limit) {
        int pause = limit ? 2880 : 1280;
        return peak < 100 || samples - activeUntil < pause || samples - lastWord * 16000 < pause
                || activeUntil > lastWord * 16000 + 3200;
    }

    void reset() { samples = activeUntil = peak = 0; }
}
