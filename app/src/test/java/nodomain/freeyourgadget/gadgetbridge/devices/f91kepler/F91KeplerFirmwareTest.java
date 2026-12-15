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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The version gate must (1) read the bench image's {@code -bl} suffix without
 * choking, (2) compare numerically so 2.9 &lt; 2.16 &lt; 3.0, (3) never hide a
 * base (2.x-threshold) setting when the version is unknown -- a device that
 * has not connected yet must show the base set, not nothing -- and (4) offer
 * the firmware 3.1 surface only once the watch is KNOWN to run 3.1.
 */
public class F91KeplerFirmwareTest {

    @Test
    public void parsesPlainAndSuffixedVersions() {
        assertArrayEquals(new int[]{3, 0, 0}, F91KeplerFirmware.parse("3.0.0"));
        assertArrayEquals(new int[]{3, 0, 0}, F91KeplerFirmware.parse("3.0.0-bl"));
        assertArrayEquals(new int[]{2, 31, 7}, F91KeplerFirmware.parse("v2.31.7-bl"));
        assertArrayEquals(new int[]{2, 16, 12}, F91KeplerFirmware.parse(" 2.16.12 "));
    }

    @Test
    public void rejectsGarbage() {
        assertNull(F91KeplerFirmware.parse(null));
        assertNull(F91KeplerFirmware.parse(""));
        assertNull(F91KeplerFirmware.parse("unknown"));
        assertNull(F91KeplerFirmware.parse("2.16"));
    }

    @Test
    public void comparesNumericallyNotLexically() {
        assertTrue(F91KeplerFirmware.compare(new int[]{2, 9, 0}, new int[]{2, 16, 0}) < 0);
        assertTrue(F91KeplerFirmware.compare(new int[]{2, 16, 0}, new int[]{3, 0, 0}) < 0);
        assertTrue(F91KeplerFirmware.compare(new int[]{3, 0, 0}, new int[]{3, 0, 0}) == 0);
        assertTrue(F91KeplerFirmware.compare(new int[]{10, 0, 0}, new int[]{9, 99, 99}) > 0);
    }

    @Test
    public void gatesOnlyWhenTheVersionIsKnownAndOlder() {
        // 3.0.0 has everything
        assertFalse(F91KeplerFirmware.knownBelow("3.0.0-bl", F91KeplerFirmware.MIN_BRIGHTNESS));
        assertFalse(F91KeplerFirmware.knownBelow("3.0.0-bl", F91KeplerFirmware.MIN_RADIO_SCHEDULE));
        assertTrue(F91KeplerFirmware.atLeast("3.0.0-bl", F91KeplerFirmware.MIN_ALERTS));
        // the version each feature shipped in is itself capable
        assertFalse(F91KeplerFirmware.knownBelow("2.25.0", F91KeplerFirmware.MIN_BRIGHTNESS));
        assertFalse(F91KeplerFirmware.knownBelow("2.16.0", F91KeplerFirmware.MIN_IMAGE));
        // one below is not
        assertTrue(F91KeplerFirmware.knownBelow("2.24.0", F91KeplerFirmware.MIN_BRIGHTNESS));
        assertTrue(F91KeplerFirmware.knownBelow("2.22.4", F91KeplerFirmware.MIN_ALERTS));
        assertTrue(F91KeplerFirmware.knownBelow("2.25.9", F91KeplerFirmware.MIN_RADIO_SCHEDULE));
        assertTrue(F91KeplerFirmware.knownBelow("2.15.2", F91KeplerFirmware.MIN_MODE_ORDER_10));
        // unknown never hides anything
        assertFalse(F91KeplerFirmware.knownBelow(null, F91KeplerFirmware.MIN_BRIGHTNESS));
        assertFalse(F91KeplerFirmware.knownBelow("", F91KeplerFirmware.MIN_BRIGHTNESS));
        assertFalse(F91KeplerFirmware.knownBelow("garbage", F91KeplerFirmware.MIN_BRIGHTNESS));
        assertFalse(F91KeplerFirmware.atLeast(null, F91KeplerFirmware.MIN_BRIGHTNESS));
    }

    @Test
    public void gatesTheWholeThreeOneBatchOnOneThreshold() {
        assertTrue(F91KeplerFirmware.knownBelow("3.0.3-bl", F91KeplerFirmware.MIN_31));
        assertTrue(F91KeplerFirmware.knownBelow("2.31.7", F91KeplerFirmware.MIN_31));
        assertFalse(F91KeplerFirmware.knownBelow("3.1.0-bl", F91KeplerFirmware.MIN_31));
        assertFalse(F91KeplerFirmware.knownBelow("3.1.1", F91KeplerFirmware.MIN_31));
        assertFalse(F91KeplerFirmware.knownBelow("3.10.0", F91KeplerFirmware.MIN_31));
        assertFalse(F91KeplerFirmware.knownBelow(null, F91KeplerFirmware.MIN_31));
        assertFalse(F91KeplerFirmware.atLeast(null, F91KeplerFirmware.MIN_31));
        assertTrue(F91KeplerFirmware.atLeast("3.1.0-bl", F91KeplerFirmware.MIN_31));
    }

    /**
     * has31 is the one answer for "show / write the 3.1 surface?": only a watch
     * that has reported 3.1+ gets it. The shipped 3.0.3 watches, an unread
     * device and garbage all get the base set -- the opposite default from the
     * 2.x thresholds, on purpose (see F91KeplerFirmware).
     */
    @Test
    public void offersTheThreeOneSurfaceOnlyToAKnownThreeOneWatch() {
        assertTrue(F91KeplerFirmware.has31("3.1.0"));
        assertTrue(F91KeplerFirmware.has31("3.1.0-bl"));
        assertTrue(F91KeplerFirmware.has31("3.1.1"));
        assertTrue(F91KeplerFirmware.has31("3.1.90-bl"));
        assertTrue(F91KeplerFirmware.has31("3.2.0"));
        assertTrue(F91KeplerFirmware.has31("4.0.0"));
        assertFalse(F91KeplerFirmware.has31("3.0.3"));
        assertFalse(F91KeplerFirmware.has31("3.0.3-bl"));
        assertFalse(F91KeplerFirmware.has31("3.0.99"));
        assertFalse(F91KeplerFirmware.has31("2.31.7"));
        assertFalse(F91KeplerFirmware.has31(null));
        assertFalse(F91KeplerFirmware.has31(""));
        assertFalse(F91KeplerFirmware.has31("N/A"));
        assertFalse(F91KeplerFirmware.has31("unknown"));
    }

    @Test
    public void has32GatesTheSoundSettings() {
        assertTrue(F91KeplerFirmware.has32("3.2.0"));
        assertTrue(F91KeplerFirmware.has32("3.2.1-bl"));
        assertTrue(F91KeplerFirmware.has32("3.2.0-rc6-bl-rmt"));
        assertFalse(F91KeplerFirmware.has32("3.1.24"));
        assertFalse(F91KeplerFirmware.has32(null));
    }

    @Test
    public void lostPhoneAlertNeeds322() {
        assertTrue(F91KeplerFirmware.hasLostAlert("3.2.2"));
        assertTrue(F91KeplerFirmware.hasLostAlert("3.2.2-bl"));
        assertFalse(F91KeplerFirmware.hasLostAlert("3.2.1"));
        assertFalse(F91KeplerFirmware.hasLostAlert(null));
    }

    @Test
    public void wideTimezoneNeeds332IncludingPreReleases() {
        final int[] min = F91KeplerFirmware.MIN_WIDE_TZ;
        assertTrue(F91KeplerFirmware.atLeast("3.3.2", min));
        assertTrue(F91KeplerFirmware.atLeast("3.3.2-rc3-bl", min));
        assertTrue(F91KeplerFirmware.atLeast("3.4.0", min));
        assertFalse(F91KeplerFirmware.atLeast("3.3.1-rc2", min));
        assertFalse(F91KeplerFirmware.atLeast(null, min));
    }

    @Test
    public void connectSetupStartsOncePerVersionReport() {
        // Reports before the firmware revision was read carry no version.
        assertFalse(F91KeplerFirmware.isNewReport(null, null));
        // The first report with the version starts the setup ...
        assertTrue(F91KeplerFirmware.isNewReport(null, "3.3.2-bl"));
        // ... later reports of the same connection (another characteristic read) do not.
        assertFalse(F91KeplerFirmware.isNewReport("3.3.2-bl", "3.3.2-bl"));
        assertFalse(F91KeplerFirmware.isNewReport("3.3.2-bl", null));
        // A different version (not expected within one connection) is taken.
        assertTrue(F91KeplerFirmware.isNewReport("3.1.24-bl", "3.3.2-bl"));
    }

    @Test
    public void pairingPressFrom337() {
        assertFalse(F91KeplerFirmware.hasPairingPress("3.3.6"));
        assertFalse(F91KeplerFirmware.hasPairingPress(null));
        assertTrue(F91KeplerFirmware.hasPairingPress("3.3.7-rc2-bl"));
        assertTrue(F91KeplerFirmware.hasPairingPress("3.3.7"));
        assertTrue(F91KeplerFirmware.hasPairingPress("3.4.0"));
    }
}
