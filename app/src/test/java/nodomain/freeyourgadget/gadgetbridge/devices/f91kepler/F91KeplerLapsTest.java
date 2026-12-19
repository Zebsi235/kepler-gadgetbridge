/*  Copyright (C) 2026 Zebsi235

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.f91kepler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Same vectors as KeplerWatchTests/F91LapsTests.swift in the iOS app. */
public class F91KeplerLapsTest {

    private static byte[] b(final int... v) {
        final byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = (byte) v[i];
        }
        return out;
    }

    /** Lap 7, total 302 335 ms, split 41 209 ms, in slot 0. */
    private static final byte[] LAP7 = b(0x05, 0, 7, 0xFF, 0x9C, 0x04, 0x00, 0xF9, 0xA0, 0x00, 0x00);
    /** Lap 6, total 261 126 ms, split 3 723 450 ms (over an hour), in slot 1. */
    private static final byte[] LAP6 = b(0x05, 1, 6, 0x06, 0xFC, 0x03, 0x00, 0xBA, 0xD0, 0x38, 0x00);

    private static List<F91KeplerLaps.Lap> readAll(final byte[]... replies) {
        final F91KeplerLaps.Reader r = new F91KeplerLaps.Reader();
        for (final byte[] reply : replies) {
            r.accept(reply);
        }
        return r.result();
    }

    @Test
    public void decodesLapsLatestFirstAndSkipsEmptySlots() {
        final List<F91KeplerLaps.Lap> laps = readAll(LAP7, LAP6,
                b(5, 2), b(5, 3), b(5, 4), b(5, 5));
        assertEquals(Arrays.asList(
                new F91KeplerLaps.Lap(7, 302_335, 41_209),
                new F91KeplerLaps.Lap(6, 261_126, 3_723_450)), laps);
    }

    @Test
    public void allSlotsEmptyIsNoLaps() {
        assertEquals(Collections.emptyList(),
                readAll(b(5, 0), b(5, 1), b(5, 2), b(5, 3), b(5, 4), b(5, 5)));
    }

    @Test
    public void totalUsesAllFourBytes() {
        final List<F91KeplerLaps.Lap> laps = readAll(
                b(5, 0, 255, 0xFF, 0xFF, 0xFF, 0xFF, 1, 0, 0, 0),
                b(5, 1), b(5, 2), b(5, 3), b(5, 4), b(5, 5));
        assertEquals(new F91KeplerLaps.Lap(255, 0xFFFFFFFFL, 1), laps.get(0));
    }

    @Test
    public void missingOrBadAnswerSpoilsTheRead() {
        // a slot never answered
        assertNull(readAll(LAP7, b(5, 1), b(5, 2), b(5, 3), b(5, 4)));
        // a failed read
        assertNull(readAll(LAP7, null, b(5, 1), b(5, 2), b(5, 3), b(5, 4), b(5, 5)));
        // another record type (the watch refused the select)
        assertNull(readAll(LAP7, b(2, 1, 3, 0), b(5, 1), b(5, 2), b(5, 3), b(5, 4), b(5, 5)));
        // cut short, and an index past the six slots
        assertNull(readAll(b(5, 0, 7, 1, 2, 3), b(5, 1), b(5, 2), b(5, 3), b(5, 4), b(5, 5)));
        assertNull(readAll(LAP7, b(5, 1), b(5, 2), b(5, 3), b(5, 4), b(5, 5), b(5, 6)));
    }

    @Test
    public void aTornReadIsUnreadable() {
        // lap 8 taken between slot 0 and slot 1: slot 1 shows lap 7 again
        final byte[] lap7again = LAP7.clone();
        lap7again[1] = 1;
        assertNull(readAll(LAP7, lap7again, b(5, 2), b(5, 3), b(5, 4), b(5, 5)));
        // a lap after an empty slot
        final byte[] lap6in2 = LAP6.clone();
        lap6in2[1] = 2;
        assertNull(readAll(LAP7, b(5, 1), lap6in2, b(5, 3), b(5, 4), b(5, 5)));
        // past 255 the count stops: a lap taken between slot 0 and slot 1 shows
        // the lap read in slot 0 again as 254, with the same total
        final byte[] at255 = LAP7.clone();
        at255[2] = (byte) 255;
        final byte[] again254 = LAP7.clone();
        again254[1] = 1;
        again254[2] = (byte) 254;
        assertNull(readAll(at255, again254, b(5, 2), b(5, 3), b(5, 4), b(5, 5)));
    }

    @Test
    public void lapsAtTheWatchsTimeLimitAreRead() {
        // after about 50 days the watch's time stays at 0xFFFFFFFF ms: equal totals are real laps
        final byte[] end9 = b(5, 0, 9, 0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0);
        final byte[] end8 = b(5, 1, 8, 0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0);
        final List<F91KeplerLaps.Lap> laps = readAll(end9, end8, b(5, 2), b(5, 3), b(5, 4), b(5, 5));
        assertEquals(2, laps.size());
        assertEquals(9, laps.get(0).number);
        assertEquals(8, laps.get(1).number);
        // an older lap with a larger total is a torn read
        final byte[] newer = LAP6.clone();   // total 261 126
        newer[1] = 0;
        newer[2] = 7;
        final byte[] older = LAP7.clone();   // total 302 335
        older[1] = 1;
        older[2] = 6;
        assertNull(readAll(newer, older, b(5, 2), b(5, 3), b(5, 4), b(5, 5)));
    }

    @Test
    public void formatsLikeTheWatchLapLine() {
        assertEquals("00:00.00", F91KeplerLaps.time(0));
        assertEquals("00:41.20", F91KeplerLaps.time(41_209));   // hundredths cut, not rounded
        assertEquals("05:02.33", F91KeplerLaps.time(302_335));
        assertEquals("59:59.99", F91KeplerLaps.time(3_599_999));
        assertEquals("01:02:03.45", F91KeplerLaps.time(3_723_450));
        assertEquals("99:00:00.00", F91KeplerLaps.time(100L * 3_600_000));
    }

    @Test
    public void storeRoundTrips() {
        final List<F91KeplerLaps.Lap> laps = Arrays.asList(
                new F91KeplerLaps.Lap(7, 302_335, 41_209),
                new F91KeplerLaps.Lap(6, 261_126, 3_723_450));
        assertEquals(laps, F91KeplerLaps.load(F91KeplerLaps.store(laps)));
        assertTrue(F91KeplerLaps.load("").isEmpty());
        assertNull(F91KeplerLaps.load(null));
        assertNull(F91KeplerLaps.load("7:1"));
        assertNull(F91KeplerLaps.load("x:1:2"));
    }
}
