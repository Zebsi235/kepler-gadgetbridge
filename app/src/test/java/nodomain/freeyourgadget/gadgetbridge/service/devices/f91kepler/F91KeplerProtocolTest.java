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
package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventFindPhone;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants;

/**
 * Pins the F91 Kepler serializers to the firmware wire contract (little-endian,
 * signed-int16 timezone-west, UTF-8 contact truncation). These mirror the
 * companion app's F91ProtocolTest and WatchSim's length checks.
 */
public class F91KeplerProtocolTest {

    @Test
    public void time_isUint32LittleEndian() {
        assertArrayEquals(
                new byte[]{0x04, 0x03, 0x02, 0x01},
                F91KeplerProtocol.time(0x01020304L));
    }

    @Test
    public void timezoneWest_berlinCetIsNegativeInt16LE() {
        // Berlin/CET is east of UTC → -3600 s west. -3600 == 0xF1F0 → LE {F0, F1}.
        assertArrayEquals(
                new byte[]{(byte) 0xF0, (byte) 0xF1},
                F91KeplerProtocol.timezoneWest(-3600));
    }

    @Test
    public void timezoneWest_pstIsPositiveInt16LE() {
        // PST is west of UTC → +28800 s west. 28800 == 0x7080 → LE {80, 70}.
        assertArrayEquals(
                new byte[]{(byte) 0x80, 0x70},
                F91KeplerProtocol.timezoneWest(28800));
    }

    private static byte[] int32LE(final int v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static byte[] int16LE(final int v) {
        return new byte[]{(byte) v, (byte) (v >> 8)};
    }

    @Test
    public void timezoneWest_clampsOutsideInt16() {
        // UTC+10 (Sydney) = -36000 s west, UTC-10 (Hawaii) = +36000: past +-9 h 06 min.
        assertArrayEquals(int16LE(Short.MIN_VALUE), F91KeplerProtocol.timezoneWest(-36000));
        assertArrayEquals(int16LE(Short.MAX_VALUE), F91KeplerProtocol.timezoneWest(36000));
        assertArrayEquals(int16LE(Short.MIN_VALUE), F91KeplerProtocol.timezoneWest(-50400));
        assertArrayEquals(int16LE(0), F91KeplerProtocol.timezoneWest(0));
    }

    @Test
    public void timezoneWestWide_isInt32LE() {
        assertArrayEquals(new byte[]{0, 0, 0, 0}, F91KeplerProtocol.timezoneWestWide(0));
        // UTC+10 = -36000 = 0xFFFF7360 -> LE {60, 73, FF, FF}.
        assertArrayEquals(new byte[]{0x60, 0x73, (byte) 0xFF, (byte) 0xFF},
                F91KeplerProtocol.timezoneWestWide(-36000));
        assertArrayEquals(int32LE(-46800), F91KeplerProtocol.timezoneWestWide(-46800));   // UTC+13
        assertArrayEquals(int32LE(-50400), F91KeplerProtocol.timezoneWestWide(-50400));   // UTC+14
        // UTC-10 = 36000 = 0x00008CA0 -> LE {A0, 8C, 00, 00}.
        assertArrayEquals(new byte[]{(byte) 0xA0, (byte) 0x8C, 0, 0},
                F91KeplerProtocol.timezoneWestWide(36000));
        assertArrayEquals(int32LE(43200), F91KeplerProtocol.timezoneWestWide(43200));     // UTC-12
        assertArrayEquals(int32LE(-3600), F91KeplerProtocol.timezoneWestWide(-3600));     // Berlin
    }

    @Test
    public void timezoneWestWide_clampsToFirmwareRange() {
        assertArrayEquals(int32LE(-50400), F91KeplerProtocol.timezoneWestWide(-54000));   // UTC+15
        assertArrayEquals(int32LE(43200), F91KeplerProtocol.timezoneWestWide(46800));     // UTC-13
        assertArrayEquals(int32LE(-50400), F91KeplerProtocol.timezoneWestWide(Integer.MIN_VALUE));
        assertArrayEquals(int32LE(43200), F91KeplerProtocol.timezoneWestWide(Integer.MAX_VALUE));
    }

    @Test
    public void timezoneFitsInt16_boundaries() {
        assertTrue(F91KeplerProtocol.timezoneFitsInt16(0));
        assertTrue(F91KeplerProtocol.timezoneFitsInt16(32767));
        assertTrue(F91KeplerProtocol.timezoneFitsInt16(-32768));
        assertFalse(F91KeplerProtocol.timezoneFitsInt16(-36000));
        assertFalse(F91KeplerProtocol.timezoneFitsInt16(36000));
    }

    @Test
    public void timeModeAndDst_areSingleByteFlags() {
        assertArrayEquals(new byte[]{0x01}, F91KeplerProtocol.timeMode(true));
        assertArrayEquals(new byte[]{0x00}, F91KeplerProtocol.timeMode(false));
        assertArrayEquals(new byte[]{0x01}, F91KeplerProtocol.dst(true));
        assertArrayEquals(new byte[]{0x00}, F91KeplerProtocol.dst(false));
    }

    @Test
    public void contactName_truncatesAsciiToMaxBytes() {
        final String name = "abcdefghijklmnopqrstuvwxyz"; // 26 ASCII chars
        final byte[] out = F91KeplerProtocol.contactName(name);
        assertEquals(F91KeplerConstants.CONTACT_NAME_MAX_BYTES, out.length);
        assertArrayEquals("abcdefghijklmnopqrst".getBytes(StandardCharsets.UTF_8), out);
    }

    @Test
    public void contactName_neverSplitsMultiByteCodepoint() {
        // "ä" is 2 UTF-8 bytes; 11 of them = 22 bytes > 20. Must stop at 10 (=20 bytes).
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 11; i++) {
            sb.append('ä');
        }
        final byte[] out = F91KeplerProtocol.contactName(sb.toString());
        assertEquals(20, out.length);
        // Decodes cleanly back to 10 'ä' with no replacement char.
        assertEquals("ääääääääää", new String(out, StandardCharsets.UTF_8));
    }

    @Test
    public void weatherTemperature_isSignedByteClampedToInt8() {
        assertArrayEquals(new byte[]{23}, F91KeplerProtocol.weatherTemperature(23));
        assertArrayEquals(new byte[]{(byte) -5}, F91KeplerProtocol.weatherTemperature(-5));
        assertArrayEquals(new byte[]{127}, F91KeplerProtocol.weatherTemperature(200));    // clamp high
        assertArrayEquals(new byte[]{(byte) -128}, F91KeplerProtocol.weatherTemperature(-200)); // clamp low
    }

    @Test
    public void weatherCondition_clampsToEnumRange() {
        assertArrayEquals(new byte[]{0}, F91KeplerProtocol.weatherCondition(0));
        assertArrayEquals(new byte[]{7}, F91KeplerProtocol.weatherCondition(7));
        assertArrayEquals(new byte[]{7}, F91KeplerProtocol.weatherCondition(99)); // out of range
    }

    @Test
    public void owmToCondition_mapsGroupsToWatchEnum() {
        assertEquals(F91KeplerConstants.WX_STORM, F91KeplerProtocol.owmToCondition(211));
        assertEquals(F91KeplerConstants.WX_RAIN, F91KeplerProtocol.owmToCondition(300));
        assertEquals(F91KeplerConstants.WX_RAIN, F91KeplerProtocol.owmToCondition(500));
        assertEquals(F91KeplerConstants.WX_HEAVY_RAIN, F91KeplerProtocol.owmToCondition(502));
        assertEquals(F91KeplerConstants.WX_SNOW, F91KeplerProtocol.owmToCondition(601));
        assertEquals(F91KeplerConstants.WX_FOG, F91KeplerProtocol.owmToCondition(741));
        assertEquals(F91KeplerConstants.WX_SUN, F91KeplerProtocol.owmToCondition(800));
        assertEquals(F91KeplerConstants.WX_HALF_SUN, F91KeplerProtocol.owmToCondition(801));
        assertEquals(F91KeplerConstants.WX_CLOUD, F91KeplerProtocol.owmToCondition(804));
    }

    @Test
    public void musicCommand_mapsPlaybackBytesToMediaEvents() {
        assertEquals(GBDeviceEventMusicControl.Event.PLAYPAUSE,
                F91KeplerProtocol.musicCommand(F91KeplerConstants.MUSIC_CMD_PLAY_PAUSE));
        assertEquals(GBDeviceEventMusicControl.Event.NEXT,
                F91KeplerProtocol.musicCommand(F91KeplerConstants.MUSIC_CMD_NEXT));
        assertEquals(GBDeviceEventMusicControl.Event.PREVIOUS,
                F91KeplerProtocol.musicCommand(F91KeplerConstants.MUSIC_CMD_PREV));
    }

    // --- issue #209: the watch's timer/alarm alert -------------------------
    // There is no findPhoneCommand test upstream, so these also stand in as the
    // first coverage of a watch->phone notify decoder in this fork.

    @Test
    public void alertEvent_ringsForBothTimerAndAlarm() {
        assertEquals(GBDeviceEventFindPhone.Event.START,
                F91KeplerProtocol.alertEvent(F91KeplerConstants.ALERT_EVENT_TIMER, false));
        assertEquals(GBDeviceEventFindPhone.Event.START,
                F91KeplerProtocol.alertEvent(F91KeplerConstants.ALERT_EVENT_ALARM, false));
    }

    @Test
    public void alertEvent_vibrateOnlyUsesTheVibrateEvent() {
        assertEquals(GBDeviceEventFindPhone.Event.START_VIBRATE,
                F91KeplerProtocol.alertEvent(F91KeplerConstants.ALERT_EVENT_TIMER, true));
        assertEquals(GBDeviceEventFindPhone.Event.START_VIBRATE,
                F91KeplerProtocol.alertEvent(F91KeplerConstants.ALERT_EVENT_ALARM, true));
    }

    @Test
    public void alertEvent_unknownByteNeverAlerts() {
        // A future firmware event must not make an older app ring for something
        // it does not understand.
        assertEquals(GBDeviceEventFindPhone.Event.UNKNOWN,
                F91KeplerProtocol.alertEvent((byte) 0x03, false));
        assertEquals(GBDeviceEventFindPhone.Event.UNKNOWN,
                F91KeplerProtocol.alertEvent((byte) 0xFF, true));
    }

    @Test
    public void alertEvent_stoppedStopsTheRingInBothModes() {
        // Firmware 3.3.2: the alert ended on the watch, so the phone stops too,
        // whether it was ringing or only vibrating.
        assertEquals(GBDeviceEventFindPhone.Event.STOP,
                F91KeplerProtocol.alertEvent(F91KeplerConstants.ALERT_EVENT_STOPPED, false));
        assertEquals(GBDeviceEventFindPhone.Event.STOP,
                F91KeplerProtocol.alertEvent(F91KeplerConstants.ALERT_EVENT_STOPPED, true));
    }

    @Test
    public void phoneStopAlsoStopsTheWatchAlert_from332() {
        assertArrayEquals(new byte[]{0x02}, F91KeplerProtocol.alertStop());
        assertTrue(F91KeplerProtocol.stopWatchAlertToo(true, "3.3.2"));
        assertTrue(F91KeplerProtocol.stopWatchAlertToo(true, "3.3.2-rc10-bl"));
        assertTrue(F91KeplerProtocol.stopWatchAlertToo(true, "3.4.0"));
        // older firmware has no write on D4F1
        assertFalse(F91KeplerProtocol.stopWatchAlertToo(true, "3.3.1-rc3-bl"));
        assertFalse(F91KeplerProtocol.stopWatchAlertToo(true, null));
        // the ring already ended (the watch said so, or it timed out): nothing to stop
        assertFalse(F91KeplerProtocol.stopWatchAlertToo(false, "3.3.2"));
    }

    @Test
    public void shouldStopAlertRing_onlyTheAlertsOwnRing() {
        final long now = 5_000_000L;
        final long userStarted = now - 30_000;     // 30 s ago
        // The alert started the ring and nothing else took it over: stop.
        assertTrue(F91KeplerProtocol.shouldStopAlertRing(true, 0, now));
        // The phone alert was off for this event (no ring started): leave the phone alone.
        assertFalse(F91KeplerProtocol.shouldStopAlertRing(false, 0, now));
        // The user rang the phone from the watch before or after the alarm:
        // ending the alarm must not end the search.
        assertFalse(F91KeplerProtocol.shouldStopAlertRing(true, userStarted, now));
        assertFalse(F91KeplerProtocol.shouldStopAlertRing(false, userStarted, now));
    }

    @Test
    public void shouldStopAlertRing_userFindPhoneExpires() {
        // Its end can be lost (Found tapped while the link is down), so after the
        // bound it no longer blocks the alarm's stop.
        final long now = 5_000_000L;
        final long max = F91KeplerProtocol.USER_FIND_PHONE_MAX_MS;
        assertFalse(F91KeplerProtocol.shouldStopAlertRing(true, now - max + 1, now));
        assertTrue(F91KeplerProtocol.shouldStopAlertRing(true, now - max, now));
        assertTrue(F91KeplerProtocol.shouldStopAlertRing(true, now - 3 * max, now));
    }

    @Test
    public void alertEvent_wireValuesMatchTheFirmware() {
        // f91_alert.h: ALERT_EVENT_TIMER = 0, ALERT_EVENT_ALARM = 1,
        // ALERT_EVENT_STOPPED = 2. If these drift the phone alerts for the
        // wrong thing.
        assertEquals(0, F91KeplerConstants.ALERT_EVENT_TIMER);
        assertEquals(1, F91KeplerConstants.ALERT_EVENT_ALARM);
        assertEquals(2, F91KeplerConstants.ALERT_EVENT_STOPPED);
    }

    @Test
    public void musicCommand_unknownByteIsUnknownEvent() {
        assertEquals(GBDeviceEventMusicControl.Event.UNKNOWN,
                F91KeplerProtocol.musicCommand((byte) 0x7F));
    }








    @Test
    public void notificationEntry_packsSlotTotalAppSender() {
        // slot 0, total 2, app "Chat", sender "John".
        assertArrayEquals(
                new byte[]{0, 2, 4, 'C', 'h', 'a', 't', 'J', 'o', 'h', 'n'},
                F91KeplerProtocol.notificationEntry(0, 2, "Chat", "John"));
    }

    @Test
    public void notificationEntry_withTokenSetsBit7AndPutsTokenAfterAppLen() {
        assertArrayEquals(
                new byte[]{1, (byte) 0x82, 4, 7, 'C', 'h', 'a', 't', 'J', 'o'},
                F91KeplerProtocol.notificationEntry(1, 2, "Chat", "Jo", 7));
    }

    @Test
    public void notificationEntry_tokenZeroKeepsOldLayout() {
        assertArrayEquals(
                F91KeplerProtocol.notificationEntry(0, 2, "Chat", "John"),
                F91KeplerProtocol.notificationEntry(0, 2, "Chat", "John", 0));
    }

    @Test
    public void dismissToken_readsSecondByte() {
        assertEquals(9, F91KeplerProtocol.dismissToken(new byte[]{2, 9}));
        assertEquals(255, F91KeplerProtocol.dismissToken(new byte[]{0, (byte) 0xFF}));
        assertEquals(0, F91KeplerProtocol.dismissToken(new byte[]{2}));
        assertEquals(0, F91KeplerProtocol.dismissToken(null));
    }

    @Test
    public void notificationEntry_emptyClearsList() {
        assertArrayEquals(new byte[]{0, 0, 0},
                F91KeplerProtocol.notificationEntry(0, 0, "", ""));
    }

    @Test
    public void notificationEntry_truncatesLongFields() {
        final byte[] out = F91KeplerProtocol.notificationEntry(
                1, 3, "VeryLongAppName", "AnExtremelyLongSenderNameHere");
        assertEquals(1, out[0]);
        assertEquals(3, out[1]);
        assertEquals(11, out[2]);                 // app truncated to 11
        assertEquals(3 + 11 + 20, out.length);    // sender truncated to 20
    }

    // --- Image Service ------------------------------------------------------

    @Test
    public void imageControlWrites_areTheBeginAndCommitOpcodes() {
        assertArrayEquals(new byte[]{0x01}, F91KeplerProtocol.imageBegin());
        assertArrayEquals(new byte[]{0x02, (byte) 0xAB}, F91KeplerProtocol.imageCommit((byte) 0xAB));
    }

    @Test
    public void imageChunks_split480BytesInto25FullChunksPlusARemainder() {
        final byte[] frame = new byte[F91KeplerConstants.IMAGE_BYTES];
        final byte[][] chunks = F91KeplerProtocol.imageChunks(frame);

        assertEquals(F91KeplerConstants.IMAGE_CHUNK_COUNT, chunks.length);
        for (int seq = 0; seq < 25; seq++) {
            assertEquals("chunk " + seq + " payload", 19, chunks[seq].length - 1);
            assertEquals("chunk " + seq + " seq byte", seq, chunks[seq][0]);
        }
        // 25 * 19 = 475, so the last chunk carries the remaining 5 bytes.
        assertEquals(5, chunks[25].length - 1);
        assertEquals(25, chunks[25][0]);
    }

    @Test
    public void imageChunks_carryTheFrameInOffsetOrder() {
        // Fill with a position-dependent pattern so a wrong offset cannot pass.
        final byte[] frame = new byte[F91KeplerConstants.IMAGE_BYTES];
        for (int i = 0; i < frame.length; i++) {
            frame[i] = (byte) (i * 7 + 1);
        }
        final byte[][] chunks = F91KeplerProtocol.imageChunks(frame);

        // Reassembling the payloads at seq*19 must reproduce the frame exactly.
        final byte[] rebuilt = new byte[F91KeplerConstants.IMAGE_BYTES];
        for (final byte[] chunk : chunks) {
            final int offset = (chunk[0] & 0xFF) * F91KeplerConstants.IMAGE_CHUNK_DATA;
            System.arraycopy(chunk, 1, rebuilt, offset, chunk.length - 1);
        }
        assertArrayEquals(frame, rebuilt);
    }

    @Test(expected = IllegalArgumentException.class)
    public void imageChunks_rejectsAWrongSizedFrame() {
        F91KeplerProtocol.imageChunks(new byte[479]);
    }

    @Test
    public void progressPercent_runsFrom0To100() {
        // begin + 26 chunks + commit = 28 writes
        assertEquals(0, F91KeplerProtocol.progressPercent(0, 28));
        assertEquals(3, F91KeplerProtocol.progressPercent(1, 28));
        assertEquals(50, F91KeplerProtocol.progressPercent(14, 28));
        assertEquals(100, F91KeplerProtocol.progressPercent(28, 28));
        assertEquals(100, F91KeplerProtocol.progressPercent(30, 28));
        assertEquals(0, F91KeplerProtocol.progressPercent(5, 0));
    }

    // --- Brightness (F2F2, issue #211) -----------------------------------

    @Test
    public void brightness_isASingleStepByte() {
        assertArrayEquals(new byte[]{0}, F91KeplerProtocol.brightness(0));
        assertArrayEquals(new byte[]{2}, F91KeplerProtocol.brightness(2));
        assertArrayEquals(new byte[]{4}, F91KeplerProtocol.brightness(4));
    }

    /** The default the settings XML declares must be the step the watch defaults
     *  to, or a fresh pairing would silently change the panel brightness. */
    @Test
    public void brightness_defaultStepMatchesTheFirmwareDefault() {
        assertArrayEquals(new byte[]{(byte) F91KeplerConstants.BRIGHTNESS_DEFAULT},
                          F91KeplerProtocol.brightness(F91KeplerConstants.BRIGHTNESS_DEFAULT));
    }

    /** A step the watch does not have is clamped here, not sent and refused: a
     *  stale preference must never make brightness unchangeable. */
    @Test
    public void brightness_clampsOutOfRangeSteps() {
        assertArrayEquals(new byte[]{0}, F91KeplerProtocol.brightness(-1));
        assertArrayEquals(new byte[]{0}, F91KeplerProtocol.brightness(Integer.MIN_VALUE));
        assertArrayEquals(new byte[]{(byte) (F91KeplerConstants.BRIGHTNESS_STEPS - 1)},
                          F91KeplerProtocol.brightness(F91KeplerConstants.BRIGHTNESS_STEPS));
        assertArrayEquals(new byte[]{(byte) (F91KeplerConstants.BRIGHTNESS_STEPS - 1)},
                          F91KeplerProtocol.brightness(Integer.MAX_VALUE));
    }

    // --- Radio schedule (B2F7, issue #213) --------------------------------

    @Test
    public void radioSchedule_packsEnabledAndTwoLittleEndianMinutes() {
        // 23:00 -> 07:00, the overnight case: 1380 -> 420.
        assertArrayEquals(new byte[]{1, (byte) 0x64, (byte) 0x05, (byte) 0xA4, (byte) 0x01},
                          F91KeplerProtocol.radioSchedule(true, 1380, 420));
    }

    @Test
    public void radioSchedule_disabledStillCarriesTheTimes() {
        // The watch ignores the bounds while disabled, but sending them keeps a
        // read-back meaningful and lets the user re-enable without re-picking.
        final byte[] got = F91KeplerProtocol.radioSchedule(false, 1380, 420);
        assertEquals(0, got[0]);
        assertEquals((byte) 0x64, got[1]);
    }

    /** A zero-length window must never be sent as enabled: the firmware refuses
     *  it, and treating it as "all day" would silence the radio permanently. */
    @Test
    public void radioSchedule_zeroLengthWindowIsSentDisabled() {
        assertEquals(0, F91KeplerProtocol.radioSchedule(true, 600, 600)[0]);
    }

    @Test
    public void radioSchedule_clampsOutOfRangeMinutes() {
        final byte[] low = F91KeplerProtocol.radioSchedule(true, -5, 420);
        assertEquals(0, low[1]);
        assertEquals(0, low[2]);
        final byte[] high = F91KeplerProtocol.radioSchedule(true, 5000, 420);
        assertEquals((byte) (1439 & 0xFF), high[1]);
        assertEquals((byte) (1439 >> 8), high[2]);
    }

    @Test
    public void minutesFromHhMm_parsesWhatTheTimePickerStores() {
        assertEquals(0, F91KeplerProtocol.minutesFromHhMm("00:00", -1));
        assertEquals(23 * 60, F91KeplerProtocol.minutesFromHhMm("23:00", -1));
        assertEquals(7 * 60 + 30, F91KeplerProtocol.minutesFromHhMm("07:30", -1));
        assertEquals(1439, F91KeplerProtocol.minutesFromHhMm("23:59", -1));
    }

    /** Garbage falls back to the default rather than to midnight -- a corrupted
     *  preference must not silence the radio at an arbitrary hour. */
    @Test
    public void minutesFromHhMm_fallsBackOnGarbage() {
        assertEquals(-1, F91KeplerProtocol.minutesFromHhMm(null, -1));
        assertEquals(-1, F91KeplerProtocol.minutesFromHhMm("", -1));
        assertEquals(-1, F91KeplerProtocol.minutesFromHhMm("23", -1));
        assertEquals(-1, F91KeplerProtocol.minutesFromHhMm("24:00", -1));
        assertEquals(-1, F91KeplerProtocol.minutesFromHhMm("12:60", -1));
        assertEquals(-1, F91KeplerProtocol.minutesFromHhMm("ab:cd", -1));
    }

    @Test
    public void imageControlMatches_onlyAcceptsAValidMatchingChecksum() {
        assertTrue(F91KeplerProtocol.imageControlMatches(new byte[]{1, 0x5A}, (byte) 0x5A));
        // Watch reports "no image".
        assertFalse(F91KeplerProtocol.imageControlMatches(new byte[]{0, 0x5A}, (byte) 0x5A));
        // Watch holds a different image.
        assertFalse(F91KeplerProtocol.imageControlMatches(new byte[]{1, 0x5B}, (byte) 0x5A));
        // Unusable answers must read as "needs uploading", never as a match.
        assertFalse(F91KeplerProtocol.imageControlMatches(new byte[]{1}, (byte) 0x5A));
        assertFalse(F91KeplerProtocol.imageControlMatches(new byte[0], (byte) 0x5A));
        assertFalse(F91KeplerProtocol.imageControlMatches(null, (byte) 0x5A));
    }

    // --- Firmware 3.2 sound -------------------------------------------------

    @Test
    public void soundCfgTakesThePayloadWithoutTheCrc() {
        // rc3+ read: [06][00] flags=0x040C quiet 22:00-07:00 lowBatt 15 bpm 60, CRC 0xBEEF
        final byte[] read = {0x06, 0x00, 0x0C, 0x04, 0x28, 0x05, (byte) 0xA4, 0x01, 0x0F, 0x3C, (byte) 0xEF, (byte) 0xBE};
        assertArrayEquals(new byte[]{0x0C, 0x04, 0x28, 0x05, (byte) 0xA4, 0x01, 0x0F, 0x3C},
                F91KeplerProtocol.soundCfg(read));
        assertEquals(0x040C, F91KeplerProtocol.soundFlags(F91KeplerProtocol.soundCfg(read)));
        // rc1 answers 6 bytes of settings
        assertEquals(6, F91KeplerProtocol.soundCfg(new byte[]{0x06, 0, 4, 0, 0, 0, 0, 0}).length);
        // another record, a short answer, nothing
        assertEquals(null, F91KeplerProtocol.soundCfg(new byte[]{0x01, 0, 1, 7, 0, 0, 0, 0}));
        assertEquals(null, F91KeplerProtocol.soundCfg(new byte[]{0x06, 0, 4}));
        assertEquals(null, F91KeplerProtocol.soundCfg(null));
    }

    @Test
    public void soundSwitchesChangeOnlyTheirBits() {
        // watch: call + text + quiet hours (bit 10) + phone DND (bit 11)
        final int watch = F91KeplerConstants.SND_CALL | F91KeplerConstants.SND_TEXT | (1 << 10) | (1 << 11);
        assertEquals(F91KeplerConstants.SND_SILENT | F91KeplerConstants.SND_CALL | F91KeplerConstants.SND_LOWBATT
                        | (1 << 10) | (1 << 11),
                F91KeplerProtocol.soundFlags(watch, true, true, false, true));
        assertEquals((1 << 10) | (1 << 11), F91KeplerProtocol.soundFlags(watch, false, false, false, false));
        assertEquals(watch | F91KeplerConstants.SND_SILENT,
                F91KeplerProtocol.soundFlagWith(watch, F91KeplerConstants.SND_SILENT, true));
        assertEquals(watch & ~F91KeplerConstants.SND_TEXT,
                F91KeplerProtocol.soundFlagWith(watch, F91KeplerConstants.SND_TEXT, false));
    }

    @Test
    public void soundCfgWriteKeepsTheRestOfThePayload() {
        final byte[] cfg = {0x0C, 0x00, 0x28, 0x05, (byte) 0xA4, 0x01, 0x0F, 0x3C};
        assertArrayEquals(new byte[]{0x06, 0x00, 0x0D, 0x00, 0x28, 0x05, (byte) 0xA4, 0x01, 0x0F, 0x3C},
                F91KeplerProtocol.soundCfgWrite(cfg, 0x000D));
        assertEquals(0x0C, cfg[0]);   // the cached copy is not changed in place
        assertArrayEquals(new byte[]{0x0C, 0x00, 0x01}, F91KeplerProtocol.soundPlay(F91KeplerConstants.TONE_BEEP));
    }

    @Test
    public void alarmSoundSnoozeKeepsToneAndEscalation() {
        // slot 2: tone 0x41 (melody slot 1), snooze 9, escalation on
        final byte[] read = {0x08, 0x02, 0x41, 0x09, 0x01};
        final byte[] p = F91KeplerProtocol.alarmSound(read, 2);
        assertArrayEquals(new byte[]{0x41, 0x09, 0x01}, p);
        assertArrayEquals(new byte[]{0x08, 0x02, 0x41, 0x0F, 0x01}, F91KeplerProtocol.alarmSoundSnooze(2, p, 15));
        assertArrayEquals(new byte[]{0x08, 0x02, 0x41, 0x00, 0x01}, F91KeplerProtocol.alarmSoundSnooze(2, p, 0));
        assertArrayEquals(new byte[]{0x08, 0x02, 0x41, 0x1E, 0x01}, F91KeplerProtocol.alarmSoundSnooze(2, p, 99));
        // rc1: two bytes, written back as two
        assertArrayEquals(new byte[]{0x03, 0x09}, F91KeplerProtocol.alarmSound(new byte[]{0x08, 0x00, 0x03, 0x09}, 0));
        // wrong slot or record
        assertEquals(null, F91KeplerProtocol.alarmSound(read, 1));
        assertEquals(null, F91KeplerProtocol.alarmSound(new byte[]{0x06, 0x02, 0x41, 0x09, 0x01}, 2));
    }

    @Test
    public void alarmSoundWriteChangesOnlyWhatWasPicked() {
        final byte[] p = {0x41, 0x09, 0x01};   // melody slot 1, snooze 9, escalation on
        // new tone, snooze and escalation stay
        assertArrayEquals(new byte[]{0x08, 0x03, 0x0A, 0x09, 0x01}, F91KeplerProtocol.alarmSoundWrite(3, p, 10, -1));
        // both
        assertArrayEquals(new byte[]{0x08, 0x03, 0x02, 0x05, 0x01}, F91KeplerProtocol.alarmSoundWrite(3, p, 2, 5));
        // neither: written back as read
        assertArrayEquals(new byte[]{0x08, 0x03, 0x41, 0x09, 0x01}, F91KeplerProtocol.alarmSoundWrite(3, p, -1, -1));
        assertArrayEquals(new byte[]{0x41, 0x09, 0x01}, p);   // the read copy is not changed in place
        // rc1 two-byte payload stays two bytes
        assertArrayEquals(new byte[]{0x08, 0x00, 0x04, 0x09}, F91KeplerProtocol.alarmSoundWrite(0, new byte[]{0x03, 0x09}, 4, -1));
    }

    @Test
    public void hourlyChimeToneRecord() {
        assertArrayEquals(new byte[]{0x07, 0x00, 0x0B},
                F91KeplerProtocol.eventTone(F91KeplerConstants.EVENT_HOURLY_CHIME, 11));
        assertEquals(2, F91KeplerProtocol.eventToneRead(new byte[]{0x07, 0x00, 0x02}, 0));
        assertEquals(0x41, F91KeplerProtocol.eventToneRead(new byte[]{0x07, 0x00, 0x41}, 0));
        assertEquals(-1, F91KeplerProtocol.eventToneRead(new byte[]{0x07, 0x04, 0x05}, 0));   // another event
        assertEquals(-1, F91KeplerProtocol.eventToneRead(new byte[]{0x08, 0x00, 0x03, 0x09}, 0));
        assertEquals(-1, F91KeplerProtocol.eventToneRead(new byte[]{0x07, 0x00}, 0));
        assertEquals(-1, F91KeplerProtocol.eventToneRead(null, 0));
        assertTrue(F91KeplerConstants.isToneChoice(F91KeplerConstants.TONE_CHIME_DEFAULT));
        assertTrue(F91KeplerConstants.isToneChoice(F91KeplerConstants.TONE_ALARM_DEFAULT));
        assertFalse(F91KeplerConstants.isToneChoice(0x41));   // a melody slot: not offered here
        assertFalse(F91KeplerConstants.isToneChoice(0));
        assertFalse(F91KeplerConstants.isToneChoice(0xFF));
    }

    /** A watch that never had a tone chosen reads 0xFF ("the event's default"): that is its own tone. */
    @Test
    public void defaultToneRefIsTheEventsTone() {
        // as read on 3.3.2-bl: 0800FF0900 (alarm 0) and 0700FF (hourly chime)
        assertEquals(F91KeplerConstants.TONE_ALARM_DEFAULT, F91KeplerConstants.resolveTone(
                F91KeplerProtocol.alarmSound(new byte[]{0x08, 0x00, (byte) 0xFF, 0x09, 0x00}, 0)[0] & 0xFF,
                F91KeplerConstants.TONE_ALARM_DEFAULT));
        assertEquals(F91KeplerConstants.TONE_CHIME_DEFAULT, F91KeplerConstants.resolveTone(
                F91KeplerProtocol.eventToneRead(new byte[]{0x07, 0x00, (byte) 0xFF}, 0),
                F91KeplerConstants.TONE_CHIME_DEFAULT));
        assertEquals(11, F91KeplerConstants.resolveTone(11, F91KeplerConstants.TONE_CHIME_DEFAULT));
        assertEquals(0, F91KeplerConstants.resolveTone(0, F91KeplerConstants.TONE_CHIME_DEFAULT));   // silent stays silent
    }

    @Test
    public void soundWritesKeepAllAlarmsOff() {
        // firmware 3.2.2: bit 14 = all alarms off, set on the watch
        final byte[] cfg = {0x0C, 0x40, 0x28, 0x05, (byte) 0xA4, 0x01, 0x0F, 0x3C};
        final int flags = F91KeplerProtocol.soundFlagWith(F91KeplerProtocol.soundFlags(cfg), F91KeplerConstants.SND_SILENT, true);
        assertEquals(0x400D, flags);
        assertArrayEquals(new byte[]{0x06, 0x00, 0x0D, 0x40, 0x28, 0x05, (byte) 0xA4, 0x01, 0x0F, 0x3C},
                F91KeplerProtocol.soundCfgWrite(cfg, flags));
        assertEquals(0x4000 | F91KeplerConstants.SND_CALL,
                F91KeplerProtocol.soundFlags(0x4000, false, true, false, false));
    }

    @Test
    public void counterValueReadsTheWatchsAnswer() {
        final byte[] rec = {0x02, 0x01, 0x0C, 0x01, 'C', 'o', 'f', 'f', 'e', 'e'};
        assertArrayEquals(new int[]{1, 268}, F91KeplerProtocol.counterValue(rec));
        assertArrayEquals("no name", new int[]{2, 0}, F91KeplerProtocol.counterValue(new byte[]{0x02, 0x02, 0, 0}));
    }

    @Test
    public void counterValueIgnoresOtherAnswers() {
        assertEquals(null, F91KeplerProtocol.counterValue(null));
        assertEquals("too short", null, F91KeplerProtocol.counterValue(new byte[]{0x02, 0x00, 0x05}));
        assertEquals("alarm record", null, F91KeplerProtocol.counterValue(new byte[]{0x01, 0x00, 1, 7, 30, 0}));
        assertEquals("bad index", null, F91KeplerProtocol.counterValue(new byte[]{0x02, 0x03, 1, 0}));
    }

    @Test
    public void restedMillivoltsFromDiagnostics() {
        final byte[] diag = new byte[52];
        diag[37] = (byte) 0xAB;   // 2987 mV = 0x0BAB
        diag[38] = 0x0B;
        assertEquals(2987, F91KeplerProtocol.restedMillivolts(diag));
        assertEquals("39 bytes are enough", 2987,
                F91KeplerProtocol.restedMillivolts(java.util.Arrays.copyOf(diag, 39)));
    }

    @Test
    public void restedMillivoltsUnknown() {
        assertEquals(-1, F91KeplerProtocol.restedMillivolts(null));
        assertEquals("older firmware or small MTU", -1, F91KeplerProtocol.restedMillivolts(new byte[38]));
        assertEquals("not measured yet", -1, F91KeplerProtocol.restedMillivolts(new byte[52]));
        final byte[] diag = new byte[52];
        diag[37] = (byte) 0xFF;
        diag[38] = (byte) 0xFF;
        assertEquals(-1, F91KeplerProtocol.restedMillivolts(diag));
    }
}
