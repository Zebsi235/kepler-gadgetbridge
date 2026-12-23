package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import org.junit.Test;
import java.util.zip.CRC32;
import static org.junit.Assert.*;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceStream.*;

public class VoiceStreamTest {
    private static VoiceStream start() {
        VoiceStream s = new VoiceStream(42);
        s.event(new byte[]{1, START, 42, 0, 0, 0, 10}, 0);
        return s;
    }

    private static byte[] frame(int seq, int n) {
        return read(new byte[12 + (n + 1) / 2]).putInt(42).putShort((short) seq)
                .putShort((short) 0).put((byte) 0).putShort((short) n).array();
    }

    private static byte[] end(int n) {
        CRC32 crc = new CRC32();
        crc.update(new byte[(n + 1) / 2]);
        return read(new byte[17]).put((byte) 1).put((byte) END).putInt(42)
                .putShort((short) ((n + 319) / 320)).putInt(n).putInt((int) crc.getValue()).array();
    }

    @Test public void gates() {
        byte[] caps = {1,7,1,8,(byte) 175,0};
        for (int mtu : new int[]{23,174,175,247}) assertEquals(mtu >= 175, supported(caps, mtu));
        caps[0]++;
        assertFalse(supported(caps, 247));
        assertFalse(supported(null, 247));
        assertArrayEquals(new byte[]{1,5,42,0,0,0,(byte) 144,1}, command(42,5,400));
        assertEquals(2, result(42,4,"ü")[7]);
        assertThrows(IllegalArgumentException.class, () -> command(42,3,1));
    }

    @Test public void answersConvertOnlyGreekBeforeTheCut() {
        assertEquals("Geia sou", preview("Γειά σου"));
        assertEquals("Müsli 🥣", preview("Müsli 🥣"));
        assertEquals("123456789012345678901234", preview("123456789012345678901234"));
        assertEquals("123456789012345678901...", preview("1234567890123456789012345"));
        // 12 characters fit the Voice screen: "Mueller: 1000" would show as "Mueller: 100".
        assertEquals("Müller: 1000", preview("Müller: 1000"));
        assertEquals("Grüße für Müller: 12 Uhr", preview("Grüße für Müller: 12 Uhr"));
        // 23 Greek letters, but 27 Latin ones.
        assertEquals("Thessaloniki, psychi,...", preview("Θεσσαλονίκη, ψυχή, θέμα"));
    }

    // Escapes, so that an editor can't compose the letters.
    @Test public void answersComposeOnlyGreek() {
        // NFC would make the first letter two characters and push out the last digit.
        String hindi = "\u095E\u094B\u0928: 1234567";
        assertEquals(hindi, preview(hindi));
        String umlaut = "Mu\u0308ller: 1000";
        assertEquals(umlaut, preview(umlaut));
        assertEquals("Geia sou", preview("Γεια\u0301 σου"));
        assertEquals("oy oy", preview("ου\u0308 ο\u0301υ"));
    }

    @Test public void cancelIsBoundToOneSession() {
        byte[] c = {1,CANCEL,42,0,0,0,1};
        assertTrue(isCancel(c,42));
        assertFalse(isCancel(c,43));
        c[6] = 8;
        assertFalse(isCancel(c,42));
        c[0] = 2;
        c[6] = 1;
        assertFalse(isCancel(c,42));
    }

    @Test public void lowNibbleFirst() {
        byte[] f = frame(0, 4);
        f[12] = 0x17;
        f[13] = (byte) 0xf0;
        assertArrayEquals(new short[]{11,17,18,-5}, start().audio(f,0));
    }

    @Test public void drain() {
        for (int n : new int[]{321,48000,128000}) {
            VoiceStream s = start();
            int last = (n - 1) / 320;
            for (int i = 0; i < last; i++) s.audio(frame(i,320),0);
            s.event(end(n),10);
            assertFalse(s.complete());
            s.audio(frame(last,n - last * 320),210);
            assertTrue(s.complete());
        }
    }

    @Test public void rejectCorruption() {
        VoiceStream s = start();
        s.audio(frame(0,320),0);
        s.event(end(321),10);
        assertThrows(IllegalArgumentException.class, () -> s.audio(frame(1,1),211));
        assertThrows(IllegalArgumentException.class, () -> s.audio(frame(0,1),11));
        assertThrows(IllegalArgumentException.class, () -> s.audio(frame(2,1),11));
        for (int offset : new int[]{0,6,8,9,11,12}) {
            byte[] f = frame(1,1);
            f[offset] = (byte) 240;
            assertThrows(IllegalArgumentException.class, () -> s.audio(f,11));
        }
        byte[] f = frame(1,1);
        f[12] = 1;
        s.audio(f,11);
        assertThrows(IllegalArgumentException.class, s::complete);
    }

    @Test public void firmwareRecording() throws Exception {
        try (var lines = new java.io.BufferedReader(new java.io.InputStreamReader(
                getClass().getResourceAsStream("/kepler/voice-v1.hex")))) {
            var hex = java.util.HexFormat.of();
            VoiceStream s = new VoiceStream(arm(hex.parseHex(lines.readLine())));
            s.event(hex.parseHex(lines.readLine()),0);
            for (int i = 0; i < 150; i++) s.audio(hex.parseHex(lines.readLine()),20L * i);
            s.event(hex.parseHex(lines.readLine()),3000);
            assertTrue(s.complete());
            assertEquals(48000, s.total);
            assertNull(lines.readLine());
        }
    }
}
