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

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Stopwatch laps (firmware 3.1): the watch keeps the last {@link #SLOTS} laps of the
 * running stopwatch session and offers them read-only as Record type LAP. Select
 * {@code [0x05][slot]}, then a read answers {@code [0x05][slot][lap no][total ms u32 LE]
 * [split ms u32 LE]}, slot 0 = the latest lap. A slot without a lap answers only
 * {@code [0x05][slot]}. The lower-left button takes a lap while the stopwatch runs;
 * resetting the stopwatch clears them.
 *
 * <p>The phone only shows them: the last read is kept in the device prefs as
 * {@link F91KeplerConstants#PREF_STOPWATCH_LAPS} ({@link #store} / {@link #load}).
 */
public final class F91KeplerLaps {
    public static final int SLOTS = 6;
    private static final int LAP_LEN = 11;

    private F91KeplerLaps() {
    }

    public static final class Lap {
        /** 1-based lap number since the stopwatch was reset (the watch stops counting at 255). */
        public final int number;
        public final long totalMs;
        public final long splitMs;

        public Lap(final int number, final long totalMs, final long splitMs) {
            this.number = number;
            this.totalMs = totalMs;
            this.splitMs = splitMs;
        }

        @Override
        public boolean equals(final Object o) {
            if (!(o instanceof Lap)) {
                return false;
            }
            final Lap l = (Lap) o;
            return number == l.number && totalMs == l.totalMs && splitMs == l.splitMs;
        }

        @Override
        public int hashCode() {
            return (int) (number * 31 + totalMs * 17 + splitMs);
        }

        @Override
        public String toString() {
            return "Lap " + number + " " + time(splitMs) + " / " + time(totalMs);
        }
    }

    /**
     * Collects the answers of one read of all slots, in any order. Every slot must
     * answer (a lap or "no lap"); one unreadable answer makes the whole read unusable,
     * so an old list is never mixed with a new one.
     */
    public static final class Reader {
        private final Lap[] laps = new Lap[SLOTS];
        private final boolean[] answered = new boolean[SLOTS];
        private boolean broken;

        /** One reply (null = the read failed). */
        public void accept(@Nullable final byte[] rec) {
            if (rec == null || rec.length < 2 || rec[0] != F91KeplerConstants.REC_LAP
                    || (rec[1] & 0xFF) >= SLOTS) {
                broken = true;
                return;
            }
            final int slot = rec[1] & 0xFF;
            if (rec.length == 2) {
                answered[slot] = true;
                return;
            }
            if (rec.length < LAP_LEN) {
                broken = true;
                return;
            }
            laps[slot] = new Lap(rec[2] & 0xFF, u32(rec, 3), u32(rec, 7));
            answered[slot] = true;
        }

        /**
         * The laps, latest first; null while a slot is missing, after a bad answer, or
         * when the laps do not count down one by one (a lap was taken or the stopwatch
         * reset during the read).
         */
        @Nullable
        public List<Lap> result() {
            if (broken) {
                return null;
            }
            final List<Lap> out = new ArrayList<>();
            for (int i = 0; i < SLOTS; i++) {
                if (!answered[i]) {
                    return null;
                }
                if (laps[i] == null) {
                    continue;
                }
                if (out.size() != i
                        || (i > 0 && laps[i].number != laps[i - 1].number - 1)
                        || (i > 0 && !olderTotalFits(laps[i], laps[i - 1], laps[0].number))) {
                    return null;
                }
                out.add(laps[i]);
            }
            return Collections.unmodifiableList(out);
        }
    }

    /**
     * An older lap's total is never larger. It is equal only when the watch's
     * time stopped at its 32-bit end (about 50 days), or when the count stopped
     * at 255 and one lap was read twice (a lap taken during the read): equal
     * totals are refused only then.
     */
    private static boolean olderTotalFits(final Lap older, final Lap newer, final int latestNumber) {
        return older.totalMs < newer.totalMs || (older.totalMs == newer.totalMs && latestNumber < 255);
    }

    private static long u32(final byte[] b, final int at) {
        return (b[at] & 0xFFL) | ((b[at + 1] & 0xFFL) << 8)
                | ((b[at + 2] & 0xFFL) << 16) | ((b[at + 3] & 0xFFL) << 24);
    }

    /** Pref value: "number:total:split" per lap, comma-separated, latest first; "" = no laps. */
    public static String store(final List<Lap> laps) {
        final StringBuilder sb = new StringBuilder();
        for (final Lap l : laps) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(l.number).append(':').append(l.totalMs).append(':').append(l.splitMs);
        }
        return sb.toString();
    }

    /** The stored laps; null if never read (or the value is not ours). */
    @Nullable
    public static List<Lap> load(@Nullable final String stored) {
        if (stored == null) {
            return null;
        }
        final List<Lap> out = new ArrayList<>();
        if (stored.isEmpty()) {
            return out;
        }
        try {
            for (final String item : stored.split(",")) {
                final String[] p = item.split(":");
                if (p.length != 3) {
                    return null;
                }
                out.add(new Lap(Integer.parseInt(p[0]), Long.parseLong(p[1]), Long.parseLong(p[2])));
            }
        } catch (final NumberFormatException e) {
            return null;
        }
        return out;
    }

    /**
     * As the watch's lap line shows it: MM:SS.cc, HH:MM:SS.cc from one hour on
     * (hundredths cut, not rounded; the watch stops at 99 hours).
     */
    public static String time(final long ms) {
        final long cs = ms / 10;
        final long h = Math.min(cs / 360_000, 99);
        final long m = cs / 6_000 % 60;
        final long s = cs / 100 % 60;
        final long c = cs % 100;
        return h > 0
                ? String.format(Locale.ROOT, "%02d:%02d:%02d.%02d", h, m, s, c)
                : String.format(Locale.ROOT, "%02d:%02d.%02d", m, s, c);
    }
}
