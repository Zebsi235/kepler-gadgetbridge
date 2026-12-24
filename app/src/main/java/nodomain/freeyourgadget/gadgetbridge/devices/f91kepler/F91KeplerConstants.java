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

import java.util.UUID;

/**
 * GATT contract for the F91 Kepler watch (custom Casio F-91W replacement,
 * CC2640R2F, firmware v3.1.0). Pinned to the firmware sources under
 * {@code Firmware/f91_kepler_app/PROFILES/}; the retired WatchSim peer
 * ({@code archive/WatchSim/}) no longer tracks this surface. All multi-byte
 * values are little-endian.
 */
public final class F91KeplerConstants {
    private F91KeplerConstants() {
    }

    /** All custom services share this base; only the 16-bit field varies. */
    private static UUID base(final String shortHex) {
        return UUID.fromString("FA35" + shortHex + "-7989-11EB-9439-0242AC130002");
    }

    // Notification Service: bar bitmask (R/W) + incoming call/text popups (W).
    public static final UUID UUID_SERVICE_NOTIFICATION = base("A2F0");
    public static final UUID UUID_CHAR_NOTIFICATION_BAR = base("A2F1");
    public static final UUID UUID_CHAR_INCOMING_CALL = base("A2F2");
    public static final UUID UUID_CHAR_INCOMING_TEXT = base("A2F3");
    // NotificationEntry (history feed, write-only): [slot][total][appLen][app][sender].
    public static final UUID UUID_CHAR_NOTIFICATION_ENTRY = base("A2F4");
    // NotificationDismiss (notify, firmware 3.3.4): [slot][token] when the user
    // dismisses a history entry on the watch. A watch that has it also takes a
    // token in NotificationEntry (bit 7 of total, the token after appLen).
    public static final UUID UUID_CHAR_NOTIFICATION_DISMISS = base("A2F5");
    /** ATT MTU asked for after the connect setup; the watch answers with what its
     *  heap allows (23 on firmware before 3.3.4), and that is what is used. */
    public static final int MTU_REQUEST = 247;

    // Clock Service: time (uint32 LE epoch), timezone (int16 LE seconds west),
    // time mode (0=12h/1=24h), DST (0/1), alarm time (uint32 LE absolute epoch,
    // 0=disabled), alarm enabled (0/1). All R/W.
    public static final UUID UUID_SERVICE_CLOCK = base("B2F0");
    public static final UUID UUID_CHAR_TIME = base("B2F1");
    public static final UUID UUID_CHAR_TIMEZONE = base("B2F2");
    public static final UUID UUID_CHAR_TIME_MODE = base("B2F3");
    public static final UUID UUID_CHAR_DST = base("B2F4");
    public static final UUID UUID_CHAR_ALARM_TIME = base("B2F5");
    public static final UUID UUID_CHAR_ALARM_ENABLED = base("B2F6");

    // Device Control Service: command (W) + diagnostics (R, 28 bytes as of
    // firmware v3.0.0 -- the block grows by appending, so parse by offset).
    // Layout and per-byte meaning: f91_device_control_service.h/.c.
    public static final UUID UUID_SERVICE_DEVICE_CONTROL = base("C2F0");
    public static final UUID UUID_CHAR_DEVICE_COMMAND = base("C2F1");
    public static final UUID UUID_CHAR_DIAGNOSTICS = base("C2F2");

    // Weather Service (firmware P4): temperature (int8, already in the user's
    // unit -- the watch shows a bare integer + degree mark) + condition enum.
    // Both write-only.
    public static final UUID UUID_SERVICE_WEATHER = base("E2F0");
    public static final UUID UUID_CHAR_WEATHER_TEMP = base("E2F1");
    public static final UUID UUID_CHAR_WEATHER_CONDITION = base("E2F2");

    // Music Control Service (firmware P6): a single NOTIFY-only PlaybackCmd char.
    // The watch pushes a playback command (the watch is a remote); Gadgetbridge
    // subscribes and drives the phone's media session.
    public static final UUID UUID_SERVICE_MUSIC = base("D2F0");
    public static final UUID UUID_CHAR_MUSIC_CMD = base("D2F1");

    // PlaybackCmd byte values, 1:1 with the firmware's f91_music.h music_cmd_t.
    public static final byte MUSIC_CMD_PLAY_PAUSE = 0x00;
    public static final byte MUSIC_CMD_NEXT = 0x01;
    public static final byte MUSIC_CMD_PREV = 0x02;

    // Find Phone Service: a single NOTIFY-only FindPhoneCmd char. The watch
    // pushes a ring/stop command; Gadgetbridge rings the phone (GBDeviceEventFindPhone).
    public static final UUID UUID_SERVICE_FIND_PHONE = base("D3F0");
    public static final UUID UUID_CHAR_FIND_PHONE_CMD = base("D3F1");

    // FindPhoneCmd byte values, 1:1 with the firmware's f91_find_phone.h.
    public static final byte FIND_PHONE_CMD_RING = 0x00;
    public static final byte FIND_PHONE_CMD_STOP = 0x01;

    // Alert Service (firmware v2.23.0, issue #209): a single notify-only
    // AlertEvent char. The watch pushes it when its TIMER expires or its ALARM
    // fires, so this phone can ring/vibrate as a backup -- the watch's alarm is
    // visual-only (no buzzer, no motor), so an alert nobody is looking at is
    // otherwise missed entirely.
    //
    // Deliberately NOT a reuse of the Find Phone ring: GBDeviceEventFindPhone
    // has a fixed meaning and UX, and reusing it would make an alarm
    // indistinguishable from a find-my-watch ring, with no way to offer the
    // per-event toggles below.
    public static final UUID UUID_SERVICE_ALERT = base("D4F0");
    public static final UUID UUID_CHAR_ALERT_EVENT = base("D4F1");

    /** AlertEvent byte values, 1:1 with the firmware's f91_alert.h. */
    public static final byte ALERT_EVENT_TIMER = 0x00;
    public static final byte ALERT_EVENT_ALARM = 0x01;
    /** Firmware 3.3.2+: the alarm/timer alert ended on the watch (button,
     *  snooze or its own 60 s timeout), so the phone stops ringing too. */
    public static final byte ALERT_EVENT_STOPPED = 0x02;
    /** Firmware 3.3.2+: written by the phone, stops the watch's alarm/timer
     *  alert (a dismiss, not a snooze); nothing ringing = no-op. Encrypted write. */
    public static final byte ALERT_CMD_STOP = 0x02;
    /** The watch's own alert ring length (f91_clock.c F91_ALERT_TIMEOUT_MS).
     *  Older firmware never sends STOPPED, so the phone stops itself after this. */
    public static final long ALERT_RING_TIMEOUT_MS = 60_000;

    // UI Config Service (firmware P7): a single ModeOrder char carrying the
    // enabled set + display order of the watch's modes as a 1..10 byte array of
    // mode ids (F91_UI_CONFIG_MAX_MODES, raised to 10 in firmware v2.16.0).
    // READ + encrypted-WRITE.
    public static final UUID UUID_SERVICE_UI_CONFIG = base("F2F0");
    public static final UUID UUID_CHAR_MODE_ORDER = base("F2F1");
    /**
     * Brightness, encrypted read + write, one byte (firmware v2.25.0, issue
     * #211). The value is a STEP INDEX on the watch's ladder, not an SSD1306
     * contrast byte: the firmware owns the mapping (f91_brightness.c) precisely
     * so no phone can dim the panel to unreadable. The watch rejects a step it
     * does not have, and persists an accepted one.
     */
    public static final UUID UUID_CHAR_BRIGHTNESS = base("F2F2");

    /**
     * Brightness steps the firmware ladder has, and the step it defaults to
     * (which maps to the contrast the watch used before the setting existed).
     * Mirrors F91_BRIGHTNESS_STEPS / F91_BRIGHTNESS_DEFAULT.
     */
    public static final int BRIGHTNESS_STEPS = 5;
    public static final int BRIGHTNESS_DEFAULT = 2;

    /**
     * Radio schedule, encrypted read + write, 5 bytes (firmware v2.26.0, issue
     * #213): {@code [enabled][start u16 LE][end u16 LE]} where the two uint16s
     * are LOCAL minutes since midnight (0..1439). Wrap is allowed, so an
     * overnight 23:00->07:00 window is 1380 -> 420.
     *
     * Minutes rather than an absolute epoch (unlike the alarm, B2F5) because the
     * window has to recur daily with no phone involvement -- the phone may well
     * be disconnected at the boundary. The watch rejects an out-of-range or
     * zero-length window and keeps whatever it had.
     */
    public static final UUID UUID_CHAR_RADIO_SCHED = base("B2F7");

    /**
     * UiOptions, encrypted read + write, uint16 LE bitmask of opt-in UI switches
     * (firmware 3.1.0). Default all-off; the watch refuses a write with an
     * unknown bit, so only the UIOPT_* bits below are ever set. Persisted on the
     * watch, phone-owned: re-pushed on every 3.1 connect.
     */
    public static final UUID UUID_CHAR_UI_OPTIONS = base("F2F3");
    public static final int UIOPT_WEEKDAY = 1;          // two weekday letters on the face
    public static final int UIOPT_WEEKDAY_DE = 1 << 1;  // ... in German (MO DI MI ...)
    public static final int UIOPT_QUIET_TEXT = 1 << 2;  // texts go into the icon strip, not a popup
    public static final int UIOPT_HOURLY_CHIME = 1 << 3; // 1 s flash at the top of each hour
    /** Firmware 3.3.2: the second time zone (REC_ZONE) in the face's seconds corner. */
    public static final int UIOPT_SECOND_ZONE = 1 << 4;
    /**
     * Firmware 3.3.6: the second date layout on the Main face (three-letter
     * weekday, year, month and day; two notification icons). Only has an effect
     * while UIOPT_WEEKDAY is on; sent with or without it so the choice survives
     * a weekday off/on.
     */
    public static final int UIOPT_DATE_LAYOUT_C = 1 << 5;

    /**
     * Record, encrypted read + write (firmware 3.1.0): one typed-record channel
     * {@code [type][index][payload 0..16]} for the 3.1 data, so the batch costs
     * two characteristics of BLE heap instead of one per feature. A write with
     * no payload selects that record for the next read.
     */
    public static final UUID UUID_CHAR_RECORD = base("F2F4");
    /** 5 slots, {@code [enabled][hh][mm][daymask Mon=bit0..Sun=bit6, 0=once]}, local time. */
    public static final byte REC_ALARM = 0x01;
    /** 3 counters, {@code [value u16 LE, 0xFFFF=keep][name 0..10 printable ASCII]}. */
    public static final byte REC_COUNTER = 0x02;
    /** Index 0, {@code [rise u16 LE][set u16 LE]} local minutes, 0xFFFF = none today. */
    public static final byte REC_SUN = 0x03;
    /** 7 days, index 0 = today, {@code [condition][high i8][low i8]} in the user's unit. */
    public static final byte REC_FORECAST = 0x04;
    /** Read-only, 6 slots, index 0 = latest lap; see {@link F91KeplerLaps}. */
    public static final byte REC_LAP = 0x05;

    // Firmware 3.2 sound (docs/FW32_PROTOCOL.md in the firmware repo), Record types.
    /** SOUND_CFG: {@code [flags u16][quietStart u16][quietEnd u16][lowBattPct][bpm]}
     *  (rc1: the first 6 bytes); a read adds a settings CRC (u16). */
    public static final byte REC_SOUND_CFG = 0x06;
    /** PLAY: {@code [toneRef]} plays it once ("test on watch"), {@code [0]} stops. */
    public static final byte REC_SOUND_PLAY = 0x0C;
    /**
     * Firmware 3.3.2, index 0, RAM only (sent on every connect): the second time
     * zone, {@code [offset_now i32 LE s EAST][next_change u32 LE UTC, 0 = none]
     * [offset_after i32 LE s EAST][name 3x 'A'..'Z']}. Note: EAST, unlike B2F2.
     */
    public static final byte REC_ZONE = 0x0E;
    /** ALARM_SOUND idx 0..4: {@code [toneRef][snoozeMin][flags]} (rc1: the first 2 bytes). */
    public static final byte REC_ALARM_SOUND = 0x08;
    /** EVENT_TONE idx 0..11: {@code [toneRef]}; event 0 is the hourly chime. */
    public static final byte REC_EVENT_TONE = 0x07;
    public static final int EVENT_HOURLY_CHIME = 0;
    /** The watch's defaults: the F-91W double beep for the chime, the F-91W alarm pattern. */
    public static final int TONE_CHIME_DEFAULT = 2;
    public static final int TONE_ALARM_DEFAULT = 3;
    /** The built-in tones the app offers (arrays.xml f91_sound_tones_values, same order). */
    public static final int[] TONE_CHOICES = {2, 1, 3, 4, 5, 10, 11, 12, 13};

    /** toneRef 0xFF: "the default for that event", what a watch holds until a tone is chosen. */
    public static final int TONE_EVENT_DEFAULT = 0xFF;

    /** A toneRef as read from the watch, with 0xFF resolved to that event's own tone. */
    public static int resolveTone(final int toneRef, final int eventDefault) {
        return toneRef == TONE_EVENT_DEFAULT ? eventDefault : toneRef;
    }

    public static boolean isToneChoice(final int toneRef) {
        for (final int t : TONE_CHOICES) {
            if (t == toneRef) {
                return true;
            }
        }
        return false;
    }
    public static final int SND_SILENT = 1;          // mutes everything except alarms
    public static final int SND_CALL = 1 << 2;       // call ring (default on)
    public static final int SND_TEXT = 1 << 3;       // text beeps (default on from 3.2.0-rc7)
    public static final int SND_LOST = 1 << 6;       // lost-phone alert, 60 s after the link drops (opt-in)
    public static final int SND_LOWBATT = 1 << 7;    // low-battery sound (opt-in)
    /** The built-in beep (toneRef 1), what a text plays by default. */
    public static final byte TONE_BEEP = 1;

    public static final int ALARM_SLOTS_31 = 5;
    public static final int COUNTERS = 3;
    public static final int COUNTER_NAME_MAX = 10;
    public static final int COUNTER_KEEP_VALUE = 0xFFFF;
    public static final int FORECAST_DAYS = 7;
    public static final int SUN_NONE = 0xFFFF;

    // Image Service (firmware v2.16.0): one full-screen 1-bit image, staged in
    // 19-byte chunks and latched by a checksummed commit. RAM-only on the watch,
    // so Gadgetbridge re-pushes it on reconnect (see F91KeplerImageStore).
    public static final UUID UUID_SERVICE_IMAGE = base("A3F0");
    // ImageChunk, encrypted write: [seq][1..19 data], chunk `seq` lands at seq*19.
    public static final UUID UUID_CHAR_IMAGE_CHUNK = base("A3F1");
    // ImageControl, encrypted read + write: read [valid][xor8], write begin/commit.
    public static final UUID UUID_CHAR_IMAGE_CONTROL = base("A3F2");

    /** ImageControl write opcode: arm a transfer (invalidates the current image). */
    public static final byte IMAGE_CTRL_BEGIN = 0x01;
    /** ImageControl write opcode: latch the staged frame, followed by its xor8. */
    public static final byte IMAGE_CTRL_COMMIT = 0x02;

    /** Panel width in pixels. */
    public static final int IMAGE_WIDTH = 96;
    /** Visible panel height. The 480-byte frame covers 40 rows; row 39 is offscreen. */
    public static final int IMAGE_HEIGHT = 39;
    /** 96 columns × 5 pages — exactly one SSD1306 framebuffer. */
    public static final int IMAGE_BYTES = 480;
    /** Payload bytes per ImageChunk write (the rest of the 20-byte ATT budget). */
    public static final int IMAGE_CHUNK_DATA = 19;
    /** ceil(480 / 19): chunks 0..24 carry 19 bytes, chunk 25 carries the last 5. */
    public static final int IMAGE_CHUNK_COUNT = 26;
    /** Name of the per-device file holding the last uploaded frame. */
    public static final String IMAGE_FILE_NAME = "f91_image.bin";

    // Mode (screen) ids, 1:1 with the firmware's screen_id_t. MODE_MAIN is the
    // pinned home (always present, index 0); the rest are optional.
    public static final byte MODE_MAIN = 0;
    public static final byte MODE_NOTIF = 1;
    public static final byte MODE_TIMER = 2;
    public static final byte MODE_MUSIC = 3;
    public static final byte MODE_STOPWATCH = 4;
    public static final byte MODE_INFO = 5;
    public static final byte MODE_FLASHLIGHT = 6;
    public static final byte MODE_FINDPHONE = 7;
    public static final byte MODE_BLE = 8;        // Bluetooth mode (fw v2.15.0+)
    public static final byte MODE_IMAGE = 9;      // Image mode (fw v2.16.0+)
    // Firmware 3.1.0: opt-in screens, absent from the watch's default cycle.
    public static final byte MODE_WEATHER = 10;   // 7-day forecast
    public static final byte MODE_COUNTER0 = 11;  // named tally counters 1..3; a page
    public static final byte MODE_COUNTER1 = 12;  // whose counter has no name is
    public static final byte MODE_COUNTER2 = 13;  // skipped by the watch

    // Per-mode position preference keys (Watch-modes ordering). Value is "0"=off
    // or "1".."9" = display position; the watch order is Main, then the optional
    // modes sorted by position (ties broken by canonical id). Main has no pref
    // (always first).
    public static final String PREF_MODE_POS_NOTIF = "f91_mode_pos_notif";
    public static final String PREF_MODE_POS_TIMER = "f91_mode_pos_timer";
    public static final String PREF_MODE_POS_MUSIC = "f91_mode_pos_music";
    public static final String PREF_MODE_POS_STOPWATCH = "f91_mode_pos_stopwatch";
    public static final String PREF_MODE_POS_INFO = "f91_mode_pos_info";
    public static final String PREF_MODE_POS_FLASHLIGHT = "f91_mode_pos_flashlight";
    public static final String PREF_MODE_POS_FINDPHONE = "f91_mode_pos_findphone";
    public static final String PREF_MODE_POS_BLE = "f91_mode_pos_ble";
    public static final String PREF_MODE_POS_IMAGE = "f91_mode_pos_image";
    public static final String PREF_MODE_POS_WEATHER = "f91_mode_pos_weather";     // fw 3.1
    public static final String PREF_MODE_POS_COUNTER0 = "f91_mode_pos_counter0";   // fw 3.1
    public static final String PREF_MODE_POS_COUNTER1 = "f91_mode_pos_counter1";   // fw 3.1
    public static final String PREF_MODE_POS_COUNTER2 = "f91_mode_pos_counter2";   // fw 3.1

    // Firmware 3.1 face and notification options (UiOptions bits).
    public static final String PREF_WEEKDAY = "f91_weekday";
    /** "auto" (German when the phone's language is German), "en" or "de". */
    public static final String PREF_WEEKDAY_LANG = "f91_weekday_lang";
    public static final String PREF_HOURLY_CHIME = "f91_hourly_chime";
    /** Firmware 3.3.2: second time zone on/off, its zone id, and an optional 3-letter name. */
    public static final String PREF_SECOND_ZONE = "f91_second_zone";
    /** Firmware 3.3.6: Main face date layout, {@link #DATE_LAYOUT_NOW} or {@link #DATE_LAYOUT_C}. */
    public static final String PREF_DATE_LAYOUT = "f91_date_layout";
    public static final String DATE_LAYOUT_NOW = "now";
    public static final String DATE_LAYOUT_C = "c";
    public static final String PREF_SECOND_ZONE_ID = "f91_second_zone_id";
    public static final String PREF_SECOND_ZONE_NAME = "f91_second_zone_name";
    // Firmware 3.2 sound switches (SOUND_CFG flags) and the test button.
    public static final String PREF_SOUND_MUTE = "f91_sound_mute";
    public static final String PREF_SOUND_CALL = "f91_sound_call";
    public static final String PREF_SOUND_TEXT = "f91_sound_text";
    public static final String PREF_SOUND_LOWBATT = "f91_sound_lowbatt";
    public static final String PREF_SOUND_LOST = "f91_sound_lost";
    /** Snooze length in minutes for all five alarms ("0" = no snooze); written into ALARM_SOUND. */
    public static final String PREF_SOUND_SNOOZE = "f91_sound_snooze";
    /** The snooze length changed while the watch was away: written after the next connect. */
    public static final String PREF_SOUND_SNOOZE_DIRTY = "f91_sound_snooze_dirty";
    public static final String PREF_SOUND_TEST = "f91_sound_test";
    /** The tone of all five alarms (a toneRef, ALARM_SOUND byte 0), firmware 3.3.0. */
    public static final String PREF_SOUND_ALARM_TONE = "f91_sound_alarm_tone";
    public static final String PREF_SOUND_ALARM_TONE_DIRTY = "f91_sound_alarm_tone_dirty";
    /** The hourly chime's tone (a toneRef, EVENT_TONE 0), firmware 3.3.0. */
    public static final String PREF_SOUND_CHIME_TONE = "f91_sound_chime_tone";
    public static final String PREF_SOUND_CHIME_TONE_DIRTY = "f91_sound_chime_tone_dirty";
    /** The sound switches changed while the watch was away (a string set): only
     *  these are written after the next connect read, the others take the watch's. */
    public static final String PREF_SOUND_DIRTY_KEYS = "f91_sound_dirty_keys";
    public static final String PREF_CATEGORY_SOUND_32 = "f91_pref_category_sound";
    public static final String PREF_QUIET_TEXT = "f91_quiet_text";
    /** Counter names (fw 3.1); empty = counter not in use. */
    public static final String PREF_COUNTER_NAME_PREFIX = "f91_counter_name_";
    /** The watch's current count per counter (int, -1 = not read yet); shown, never sent. */
    public static final String PREF_COUNTER_VALUE_PREFIX = "f91_counter_value_";
    /** onReadConfiguration key: read the three counter values now (settings screen opened). */
    public static final String READ_COUNTERS = "f91_read_counters";
    /** The watch's stopwatch laps as last read ({@link F91KeplerLaps#store}); shown, never sent. */
    public static final String PREF_STOPWATCH_LAPS = "f91_stopwatch_laps";
    /** onReadConfiguration key: read the stopwatch laps now (settings screen opened). */
    public static final String READ_LAPS = "f91_read_laps";
    /** Diagnostics (C2F2) offset of the battery's rested voltage, u16 LE mV. */
    public static final int DIAG_BATTERY_RESTED_MV = 37;
    /** First battery/counter poll after the connect setup, then the interval. */
    public static final long BATTERY_POLL_FIRST_MS = 10_000;
    public static final long BATTERY_POLL_MS = 15 * 60_000;
    /** The PreferenceCategory keys that hold the rest of the 3.1 settings
     *  (res/xml/devicesettings_f91kepler_31_face.xml / _31_screens.xml); hidden
     *  by F91KeplerSettingsCustomizer until the watch reports firmware 3.1. */
    public static final String PREF_CATEGORY_FACE_31 = "f91_pref_category_face";
    public static final String PREF_CATEGORY_SCREENS_31 = "f91_pref_category_screens_31";
    public static final String PREF_CATEGORY_STOPWATCH_31 = "f91_pref_category_stopwatch";

    /** Display brightness step, "0".."4" (issue #211). */
    public static final String PREF_BRIGHTNESS = "f91_brightness";

    /** Scheduled radio-off window ("sleep times", issue #213). The two time
     *  preferences are XTimePreference, i.e. stored as "HH:mm" strings. */
    public static final String PREF_SLEEP_ENABLED = "f91_sleep_enabled";
    public static final String PREF_SLEEP_START = "f91_sleep_start";
    public static final String PREF_SLEEP_END = "f91_sleep_end";

    // Weather condition enum, 1:1 with the firmware's f91_weather.h / icon table.
    public static final int WX_SUN = 0;
    public static final int WX_HALF_SUN = 1;   // partly cloudy
    public static final int WX_CLOUD = 2;
    public static final int WX_RAIN = 3;
    public static final int WX_HEAVY_RAIN = 4;
    public static final int WX_SNOW = 5;
    public static final int WX_STORM = 6;
    public static final int WX_FOG = 7;

    // Device Control command codes (f91_device_control_service.h).
    public static final byte CMD_RESET = 0x01;
    public static final byte CMD_DISPLAY_ON = 0x10;
    public static final byte CMD_DISPLAY_OFF = 0x11;
    public static final byte CMD_DISPLAY_CLEAR = 0x12;
    public static final byte CMD_DISPLAY_TEST_TEXT = 0x13;
    public static final byte CMD_FIND_ON = 0x14;   // flash the "FIND" alert on the watch (find my watch)
    public static final byte CMD_FIND_OFF = 0x15;  // stop the flashing alert
    // Erases every bond and reboots (factory reset). Reached through the Debug
    // screen "Factory reset" and the settings' "Clear pairings" (after a confirm
    // that says what follows: the phone keeps a bond the watch no longer has and
    // must forget it in Android's Bluetooth settings before it can pair again).
    public static final byte CMD_CLEAR_BONDS = 0x16;
    /** Settings buttons (clicks forwarded to the support class). */
    public static final String PREF_LIGHT_UP = "f91_light_up";
    public static final String PREF_RESTART = "f91_restart";
    public static final String PREF_CLEAR_PAIRINGS = "f91_clear_pairings";

    // Notification bar bitmask bits (f91_notification.h).
    public static final int BIT_EMAIL = 0x01;
    public static final int BIT_TEXT = 0x02;
    public static final int BIT_VOICEMAIL = 0x04;
    public static final int BIT_MISSED_CALL = 0x08;

    /** Incoming call / text names are 0..20 raw UTF-8 bytes (no terminator). */
    public static final int CONTACT_NAME_MAX_BYTES = 20;

    // Device-specific preference keys (see res/xml/devicesettings_f91kepler.xml).
    /** Ring/vibrate this phone when the watch's TIMER expires (issue #209). */
    public static final String PREF_ALERT_TIMER = "f91_alert_timer";
    /** Ring/vibrate this phone when the watch's ALARM fires (issue #209). */
    public static final String PREF_ALERT_ALARM = "f91_alert_alarm";
    /** How to alert: "ring" or "vibrate". */
    public static final String PREF_ALERT_MODE = "f91_alert_mode";
    /**
     * Retired 2026-09-12 -- no longer in any settings XML. The time zone the app
     * writes to B2F2 is Java's getOffset(), which already includes summer time,
     * and the firmware adds a further hour whenever B2F4 is 1: with this switch on
     * the face ran one hour ahead. The app now always writes DST=0. Kept so an
     * old stored value can be recognised, never read for behaviour.
     */
    public static final String PREF_DST = "f91_dst";
    /**
     * Set when the brightness step was changed while the watch was away, so the
     * next connect (once the firmware version is known to have F2F2) pushes it.
     * Brightness is NOT re-pushed unconditionally like the sleep window: SW3 on the
     * watch's Flashlight screen also changes it, and a blind re-push on every
     * connect would undo that.
     */
    public static final String PREF_BRIGHTNESS_DIRTY = "f91_brightness_dirty";
    /**
     * Firmware before 3.1 holds one alarm time and switches it off as it rings.
     * What the app armed last: its time (epoch seconds, 0 = none) and, for a
     * one-shot, its app position and hour * 60 + minute, so a later connect knows the one-shot rang and does not arm it
     * for the next day.
     */
    public static final String PREF_LEGACY_ARMED_AT = "f91_legacy_armed_at";
    public static final String PREF_LEGACY_ONCE_POS = "f91_legacy_once_pos";
    public static final String PREF_LEGACY_ONCE_HM = "f91_legacy_once_hm";
    /** Firmware 3.1: + slot, the alarm the watch last accepted there (F91KeplerAlarmsOnWatch). */
    public static final String PREF_ALARM_ON_WATCH_PREFIX = "f91_alarm_on_watch_";
    public static final String PREF_NOTIFICATION_POPUP = "f91_notification_popup";
    /**
     * Phone-only: reconnect the watch when the phone's Bluetooth comes back on,
     * whatever Gadgetbridge's global "connect on Bluetooth enable" says (that
     * one is off by default, and the watch then stayed away until tapped).
     */
    public static final String PREF_RECONNECT_ON_BT_ON = "f91_reconnect_on_bt_on";
    public static final boolean RECONNECT_ON_BT_ON_DEFAULT = true;

    /**
     * Default for {@link #PREF_NOTIFICATION_POPUP}: the watch DOES light up for a
     * notification unless the wearer turns it off.
     *
     * A named constant rather than a literal at the call site because the value has
     * to agree with android:defaultValue in res/xml/devicesettings_f91kepler.xml,
     * and the two silently disagreeing is precisely how the watch ended up never
     * waking for a text (issue #2). F91KeplerNotificationPopupDefaultTest asserts
     * the XML and this constant match, so a change to one side fails the build.
     */
    public static final boolean PREF_NOTIFICATION_POPUP_DEFAULT = true;
    /** Opens {@link F91KeplerImageActivity}; also the onSendConfiguration key the
     *  activity uses to ask the service to upload the stored frame. */
    public static final String PREF_IMAGE_UPLOAD = "f91_image_upload";
    /** Internal, not a setting: the one-time rename of an old default name to
     *  "Kepler Watch" has run for this watch, so a name typed later is kept. */
    public static final String PREF_NAME_MIGRATED = "f91_name_kepler_watch";

    /** Internal, not a setting: the watch did not confirm the stored image twice, so
     *  connects stop re-sending it. Cleared by every Send, also one while the watch is away. */
    public static final String PREF_IMAGE_GAVE_UP = "f91_image_gave_up";

    /** Local broadcast: how a transfer to the watch is getting on (see F91KeplerTransfer). */
    public static final String ACTION_TRANSFER_STATUS = "nodomain.freeyourgadget.gadgetbridge.f91kepler.action.TRANSFER_STATUS";
    /** The watch's address, so a screen only listens to its own watch. */
    public static final String EXTRA_TRANSFER_ADDRESS = "address";
    /** {@link F91KeplerTransfer#name()}. */
    public static final String EXTRA_TRANSFER_KIND = "kind";
    /** One of the TRANSFER_STATE_* values. */
    public static final String EXTRA_TRANSFER_STATE = "state";
    /** 0-100 while {@link #TRANSFER_STATE_SENDING}. */
    public static final String EXTRA_TRANSFER_PERCENT = "percent";
    public static final int TRANSFER_STATE_SENDING = 1;
    /** The watch took it (the image: confirmed its checksum). */
    public static final int TRANSFER_STATE_DONE = 2;
    /** A write was refused or nothing moved for too long; Try again sends it anew. */
    public static final int TRANSFER_STATE_FAILED = 3;
    /** The link dropped mid-transfer; the next connect sends it again. */
    public static final int TRANSFER_STATE_INTERRUPTED = 4;
    /** Saved while the watch is away; the next connect sends it. */
    public static final int TRANSFER_STATE_WAITING = 5;
    /** onSendConfiguration key prefix + {@link F91KeplerTransfer#name()}: send that kind again. */
    public static final String PREF_TRANSFER_RETRY_PREFIX = "f91_transfer_retry_";

    // --- Live picture (the phone draws a card for the Image screen) ---------------

    /** Which live picture: a {@link F91KeplerLivePicture.Preset} value; "off" = none. */
    public static final String PREF_LIVE_PRESET = "f91_live_preset";
    /** "Send now": the onSendConfiguration key for an immediate refresh. */
    public static final String PREF_LIVE_SEND = "f91_live_send";
    /** Internal: fingerprint of the last live frame stored, so Off removes only that one. */
    public static final String PREF_LIVE_FRAME = "f91_live_frame";
    /** Internal: when the last live frame was made (epoch ms). */
    public static final String PREF_LIVE_LAST_SENT = "f91_live_last_sent";
    /** Internal: the last result in the user's words, shown under Send now. */
    public static final String PREF_LIVE_STATUS = "f91_live_status";
    /** Each refresh is one 480-byte upload and the data changes slowly: at most every 15 min. */
    public static final long LIVE_INTERVAL_MS = 15L * 60 * 1000;
    /** Live picture, crypto: the coin ("BTC", "ETH-EUR" or a CoinGecko id). */
    public static final String PREF_LIVE_COIN = "f91_live_coin";
    /** Live picture, stock: the price service (F91KeplerLiveQuote.StockService value). */
    public static final String PREF_LIVE_STOCK_SERVICE = "f91_live_stock_service";
    public static final String PREF_LIVE_STOCK_SYMBOL = "f91_live_stock_symbol";
    /** The user's own key for that service; only ever sent to it. */
    public static final String PREF_LIVE_STOCK_KEY = "f91_live_stock_key";
    public static final String PREF_LIVE_GET_KEY = "f91_live_get_key";
    /** The Internet Helper switch that allows the price requests (off by default). */
    public static final String PREF_INTERNETHELPER_ALLOW_LIVE_PRICES = "pref_key_internethelper_allow_kepler_live_prices";
    /** After the connect setup (and its image check) has settled. */
    public static final long LIVE_CONNECT_DELAY_MS = 8_000L;
}
