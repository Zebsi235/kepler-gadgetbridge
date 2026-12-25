package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

import nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.F91KeplerText;

/** One authenticated D6F0 recording. The caller discards the stream on any parse error. */
public final class VoiceStream {
    private static UUID uuid(int suffix) {
        return UUID.fromString("fa35d6f" + suffix + "-7989-11eb-9439-0242ac130002");
    }

    public static final UUID SERVICE = uuid(0), CAPS = uuid(1), COMMAND = uuid(2),
            EVENT = uuid(3), AUDIO = uuid(4), OWNER = uuid(5);
    public static final int ARM = 0x10, START = 0x11, END = 0x12, CANCEL = 0x13;

    public static boolean supported(byte[] caps, int mtu) {
        return mtu >= 175 && Arrays.equals(caps, new byte[]{1, 7, 1, 8, (byte) 175, 0});
    }

    static ByteBuffer read(byte[] packet) {
        return ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
    }

    static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid voice frame");
    }

    static int arm(byte[] data) {
        require(data.length == 7 && data[0] == 1 && data[1] == ARM && data[6] == 1);
        int session = read(data).getInt(2);
        require(session != 0);
        return session;
    }

    static boolean isCancel(byte[] data, int session) {
        return session != 0 && data.length == 7 && data[0] == 1 && data[1] == CANCEL
                && read(data).getInt(2) == session && data[6] >= 1 && data[6] <= 7;
    }

    static byte[] command(int id, int opcode, int value) {
        require(id != 0 && (opcode == 1 && value >= 0 && value <= 1
                || opcode == 2 && value >= 1 && value <= 7
                || opcode == 5 && value > 0 && value <= 400));
        ByteBuffer out = read(new byte[opcode == 5 ? 8 : 7]);
        out.put((byte) 1).put((byte) opcode).putInt(id).put((byte) value);
        if (opcode == 5) out.put((byte) (value >>> 8));
        return out.array();
    }

    /** A Greek letter and the accents typed after it. */
    private static final Pattern GREEK_WITH_ACCENTS =
            Pattern.compile("[\\u0370-\\u03FF\\u1F00-\\u1FFF][\\u0300-\\u036F]+");

    /** An answer for the watch, at most 24 characters. Greek is converted before the cut. */
    static String preview(String answer) {
        // Only Greek is touched: the Voice screen shows 12 characters, and anything that
        // gets longer (fold() spells out umlauts, NFC splits some Hindi letters) would
        // push digits off it.
        Matcher greek = GREEK_WITH_ACCENTS.matcher(answer);
        StringBuffer composed = new StringBuffer();
        while (greek.find()) {
            greek.appendReplacement(composed, Normalizer.normalize(greek.group(), Normalizer.Form.NFC));
        }
        String text = F91KeplerText.greekToLatin(greek.appendTail(composed).toString());
        return text.codePointCount(0, text.length()) <= 24 ? text
                : text.substring(0, text.offsetByCodePoints(0, 21)) + "...";
    }

    static byte[] result(int id, int status, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        require(id != 0 && status >= 0 && status <= 5 && bytes.length <= 128);
        return read(new byte[8 + bytes.length]).put((byte) 1).put((byte) 4).putInt(id)
                .put((byte) status).put((byte) bytes.length).put(bytes).array();
    }

    private static final int[] STEP = {
            7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,
            60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,
            337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,
            1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,
            5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,
            20350,22385,24623,27086,29794,32767
    };
    private static final int[] CHANGE = {-1,-1,-1,-1,2,4,6,8};
    final int id;
    private final CRC32 crc = new CRC32();
    private int predictor, index, samples, expected, checksum;
    int frames, total;
    boolean started, limit;
    long drainUntil;

    VoiceStream(int id) {
        require(id != 0);
        this.id = id;
    }

    void event(byte[] data, long now) {
        require(data.length >= 7 && data[0] == 1 && read(data).getInt(2) == id);
        if (data[1] == START) {
            require(!started && data.length == 7);
            started = true;
            return;
        }
        require(started && data[1] == END && data.length == 17 && expected == 0);
        ByteBuffer b = read(data);
        expected = b.getShort(6) & 65535;
        total = b.getInt(8);
        checksum = b.getInt(12);
        require(total > 0 && total <= 128000 && expected == (total + 319) / 320
                && expected >= frames && (data[16] == 0 || data[16] == 1));
        limit = data[16] == 1;
        drainUntil = now + 200;
    }

    boolean complete() {
        if (expected == 0 || expected != frames) return false;
        require(total == samples && (int) crc.getValue() == checksum);
        return true;
    }

    // Only a single frame of decoded PCM ever needs to be in Java memory.
    short[] audio(byte[] data, long now) {
        require(started && frames < 400 && samples == 320 * frames
                && (expected == 0 || frames < expected && now <= drainUntil)
                && data.length >= 13 && data.length <= 172);
        ByteBuffer b = read(data);
        require(b.getInt() == id && b.getShort() == frames && b.getShort() == predictor
                && b.get() == index);
        int count = b.getShort() & 65535;
        require(b.get() == 0 && count >= 1 && count <= 320 && data.length == 12 + (count + 1) / 2
                && (count % 2 == 0 || (data[data.length - 1] & 240) == 0));
        short[] pcm = new short[count];
        for (int i = 0; i < count; ++i) {
            int code = (data[12 + i / 2] >>> ((i & 1) * 4)) & 15;
            int step = STEP[index];
            int delta = (step >> 3) + ((code & 4) == 0 ? 0 : step)
                    + ((code & 2) == 0 ? 0 : step >> 1) + ((code & 1) == 0 ? 0 : step >> 2);
            predictor = Math.max(-32768, Math.min(32767, predictor + (code < 8 ? delta : -delta)));
            index = Math.max(0, Math.min(88, index + CHANGE[code & 7]));
            pcm[i] = (short) predictor;
        }
        crc.update(data, 12, data.length - 12);
        samples += count;
        frames++;
        return pcm;
    }
}
