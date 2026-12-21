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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which firmware first shipped which phone-facing feature, and a tolerant parser
 * for the watch's DIS firmware-revision string.
 *
 * The watch reports {@code "MAJOR.MINOR.PATCH"} plus an optional build suffix --
 * the bench image says {@code "3.0.0-bl"} (UART backdoor open, FW91
 * {@code Firmware/BUILD.md} 3.1). The suffix carries no feature information and
 * is ignored here.
 *
 * Every threshold below is the version whose CHANGELOG section introduced the
 * characteristic; a watch older than that simply does not have it, and writing
 * to it would be dropped by {@code TransactionBuilder} with a warning nobody
 * sees. The coordinator uses these to leave the corresponding settings out of
 * the device-settings screen, so the user is never offered a control the watch
 * cannot act on.
 *
 * Two policies, on purpose. The settings every shipped watch has (the 2.x
 * thresholds: every customer watch runs 3.0.3 or newer) are hidden only when
 * the version is known to be older ({@link #knownBelow}): a device that has
 * never connected shows the base set rather than nothing. Everything newer
 * than that baseline is the other way round ({@link #atLeast}): it is offered
 * only once the watch has reported a version that has it, so an older watch --
 * or one not read yet -- is never shown a mode or option it cannot act on, not
 * even as a hint or a disabled row. F91KeplerSettingsCustomizer.GATES lists each
 * such setting with its version and reveals it live when the version arrives.
 */
public final class F91KeplerFirmware {
    public static final int[] MIN_VOICE = {4, 1, 0};

    private F91KeplerFirmware() {
    }

    /** ModeOrder grew to the full ten screen ids (Bluetooth, Image) in 2.16.0. */
    public static final int[] MIN_MODE_ORDER_10 = {2, 16, 0};
    /** Image Service A3F0 (chunked 96x39 upload), 2.16.0. */
    public static final int[] MIN_IMAGE = {2, 16, 0};
    /** Alert Service D4F1 (timer expired / alarm fired notify), 2.23.0, issue #209. */
    public static final int[] MIN_ALERTS = {2, 23, 0};
    /** UI Config Brightness F2F2, 2.25.0, issue #211. */
    public static final int[] MIN_BRIGHTNESS = {2, 25, 0};
    /** Clock Service RadioSchedule B2F7 (radio-off windows), 2.26.0, issue #213. */
    public static final int[] MIN_RADIO_SCHEDULE = {2, 26, 0};
    /**
     * Feature batch 3.1, all at once: UiOptions F2F3 (weekday, quiet texts,
     * hourly chime), Record F2F4 (5 alarm slots, counters, forecast, sunrise/
     * sunset) and screen ids 10..13 in ModeOrder. One threshold on purpose --
     * they shipped together, so there is no per-feature split to get wrong.
     */
    public static final int[] MIN_31 = {3, 1, 0};
    /**
     * Every screen in one cycle: ModeOrder takes 1..14 ids (FW91 #261, 3.1.3).
     * Before it the cycle held Main + 9.
     */
    public static final int[] MIN_MODE_ORDER_14 = {3, 1, 3};
    /**
     * The watch folds UTF-8 text itself and draws a box for symbols it has no
     * look-alike for (FW91 fix/text-unicode, 3.1.14). Before it, any non-ASCII
     * byte drew stray pixels, so the phone folds everything to ASCII.
     */
    public static final int[] MIN_TEXT_FOLD = {3, 1, 14};
    /** Sound: the case-back piezo and its Record types (SOUND_CFG, PLAY, ...). */
    public static final int[] MIN_32 = {3, 2, 0};
    /**
     * The tone choice: the hourly chime's tone (EVENT_TONE 0) and the alarm tone
     * (ALARM_SOUND toneRef). 3.1.x has no sound records at all.
     */
    public static final int[] MIN_TONE_CHOICE = {3, 3, 0};
    /** The lost-phone alert: 3.2.1 can beep falsely ~90 s after the radio comes back on. */
    public static final int[] MIN_LOST_ALERT = {3, 2, 2};
    /**
     * TimeZone B2F2 also takes a 4-byte int32 (UTC+14..UTC-12), FW91
     * fix/timezone-range, 3.3.2. Before it only int16 (+-9 h 06 min) fits.
     */
    public static final int[] MIN_WIDE_TZ = {3, 3, 2};
    /** AlertEvent D4F1 also takes a write: ALERT_CMD_STOP stops the watch's alert (3.3.2). */
    public static final int[] MIN_ALERT_STOP = {3, 3, 2};

    /** UiOptions bit 4 + Record ZONE 0x0E: the second time zone (3.3.2). */
    public static final int[] MIN_SECOND_ZONE = {3, 3, 2};

    /** UiOptions bit 5: the second date layout on the Main face (3.3.6). */
    public static final int[] MIN_DATE_LAYOUT = {3, 3, 6};

    /**
     * A phone the watch does not know yet may only pair inside the window a short
     * lower-left press on the Bluetooth screen opens (PAIR, 2 minutes); outside it
     * the watch answers the Pairing Request with SMP 0x05 (3.3.7, F-001).
     * A watch with no pairing at all (first setup) still pairs without it.
     */
    public static final int[] MIN_PAIRING_PRESS = {3, 3, 7};

    private static final Pattern VERSION = Pattern.compile("^\\s*v?(\\d+)\\.(\\d+)\\.(\\d+)");

    /**
     * Parse {@code "3.0.0"}, {@code "3.0.0-bl"}, {@code "v2.31.7-bl"} into
     * {@code {major, minor, patch}}; {@code null} when there is no such prefix.
     */
    @Nullable
    public static int[] parse(@Nullable final String firmware) {
        if (firmware == null) {
            return null;
        }
        final Matcher m = VERSION.matcher(firmware);
        if (!m.find()) {
            return null;
        }
        try {
            return new int[]{
                    Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)),
            };
        } catch (final NumberFormatException e) {
            return null;
        }
    }

    /** Numeric (not lexical) comparison: 2.9.0 &lt; 2.16.0 &lt; 3.0.0. */
    public static int compare(final int[] a, final int[] b) {
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) {
                return a[i] < b[i] ? -1 : 1;
            }
        }
        return 0;
    }

    /**
     * True only when the firmware version is known, parseable, and older than
     * {@code min}. Null or unparseable -&gt; false, so nothing is hidden on a
     * device whose firmware has not been read yet.
     */
    public static boolean knownBelow(@Nullable final String firmware, final int[] min) {
        final int[] v = parse(firmware);
        return v != null && compare(v, min) < 0;
    }

    /** True when the version is known and at least {@code min}. */
    public static boolean atLeast(@Nullable final String firmware, final int[] min) {
        final int[] v = parse(firmware);
        return v != null && compare(v, min) >= 0;
    }

    /**
     * True only when the watch is KNOWN to run firmware 3.1 or newer. This is
     * the single answer to "show / use the 3.1 surface?" for the settings
     * screen, the alarm slot count and the support class alike: unknown is
     * NOT 3.1, so nothing 3.1 is offered or written until the watch has said
     * so over DIS.
     */
    public static boolean has31(@Nullable final String firmware) {
        return atLeast(firmware, MIN_31);
    }

    public static boolean has32(@Nullable final String firmware) {
        return atLeast(firmware, MIN_32);
    }

    public static boolean hasLostAlert(@Nullable final String firmware) {
        return atLeast(firmware, MIN_LOST_ALERT);
    }

    public static boolean hasSecondZone(@Nullable final String firmware) {
        return atLeast(firmware, MIN_SECOND_ZONE);
    }

    public static boolean hasDateLayout(@Nullable final String firmware) {
        return atLeast(firmware, MIN_DATE_LAYOUT);
    }

    public static boolean hasPairingPress(@Nullable final String firmware) {
        return atLeast(firmware, MIN_PAIRING_PRESS);
    }

    public static boolean hasToneChoice(@Nullable final String firmware) {
        return atLeast(firmware, MIN_TONE_CHOICE);
    }

    /**
     * Whether a device-information report starts this connection's setup. The
     * profile reports once per characteristic it reads, so the same version
     * arrives several times per connect (and the first reports have none yet):
     * only the first report with a version, or a different one, counts.
     */
    public static boolean isNewReport(@Nullable final String connected, @Nullable final String reported) {
        return reported != null && !reported.equals(connected);
    }
}
