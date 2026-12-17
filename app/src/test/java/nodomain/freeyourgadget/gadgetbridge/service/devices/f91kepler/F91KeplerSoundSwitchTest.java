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

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.content.SharedPreferences;

import org.junit.Test;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerSoundSwitch;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_DIRTY_KEYS;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.REC_SOUND_CFG;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.UUID_CHAR_RECORD;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerSoundSwitch.CALL;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerSoundSwitch.LOST;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerSoundSwitch.LOW_BATTERY;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerSoundSwitch.MUTE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class F91KeplerSoundSwitchTest extends TestBase {
    private static final String WATCH = "sound-test";
    // Quiet hours on, mute off. The remaining bytes must survive a switch write.
    private static final byte[] CONFIG = {2, 1, 21, 30, 7, 45};

    private class Link extends F91KeplerSupport {
        final BluetoothGattCharacteristic record = new BluetoothGattCharacteristic(UUID_CHAR_RECORD,
                BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE);
        TransactionBuilder write;

        Link() {
            super(new F91KeplerNotificationState());
            final GBDevice watch = mock(GBDevice.class);
            when(watch.getAddress()).thenReturn(WATCH);
            setContext(watch, mock(BluetoothAdapter.class), app);
        }

        @Override
        public BluetoothGattCharacteristic getCharacteristic(final UUID uuid) {
            return UUID_CHAR_RECORD.equals(uuid) ? record : null;
        }

        @Override
        public TransactionBuilder createTransactionBuilder(final String name) {
            final TransactionBuilder builder = super.createTransactionBuilder(name);
            if ("set sound switches".equals(name)) {
                write = builder;
            }
            return builder;
        }

        boolean runWrite(final boolean accepted) {
            assertNotNull("expected a sound write", write);
            final BluetoothGatt gatt = mock(BluetoothGatt.class);
            when(gatt.writeCharacteristic(record)).thenReturn(accepted);
            for (final BtLEAction action : write.getTransaction().getActions()) {
                if (!action.run(gatt)) {
                    return false;
                }
            }
            return true;
        }
    }

    @Test
    public void failedWriteIsSentWithTheUsersValueOnReconnect() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        final Link first = new Link();
        prefs.edit().putBoolean(MUTE.key, true).apply();
        first.onSendConfiguration(MUTE.key);
        first.onSoundCfgRead(CONFIG, false);
        assertFalse(first.runWrite(false));
        first.dispose();

        final Link reconnect = new Link();
        reconnect.onSoundCfgRead(CONFIG, true);
        assertTrue(MUTE.enabled(prefs));
        assertFalse(CALL.enabled(prefs));
        assertTrue(reconnect.runWrite(true));
        assertArrayEquals(new byte[]{REC_SOUND_CFG, 0, 3, 1, 21, 30, 7, 45}, reconnect.record.getValue());
        assertTrue(F91KeplerSoundSwitch.pendingKeys(prefs).isEmpty());
    }

    @Test
    public void connectAdoptsTheWatchSwitchWhenNothingIsPending() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        prefs.edit().putBoolean(MUTE.key, true).apply();
        final Link reconnect = new Link();
        reconnect.onSoundCfgRead(CONFIG, true);
        assertFalse(MUTE.enabled(prefs));
        assertNull(reconnect.write);
    }

    @Test
    public void successClearsOnlyTheEditsInThatWriteEvenIfASwitchWasToggledBack() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        // An older version of the app stored pending keys without revisions.
        prefs.edit().putBoolean(CALL.key, true)
                .putStringSet(PREF_SOUND_DIRTY_KEYS, Collections.singleton(CALL.key)).apply();
        MUTE.markPending(prefs, true);
        final Link first = new Link();
        first.onSoundCfgRead(CONFIG, true);

        MUTE.markPending(prefs, false);
        MUTE.markPending(prefs, true);
        LOW_BATTERY.markPending(prefs, true);
        assertTrue(first.runWrite(true));
        assertEquals(Set.of(MUTE.key, LOW_BATTERY.key), F91KeplerSoundSwitch.pendingKeys(prefs));
    }

    @Test
    public void anUnsupportedLostAlertStaysPendingWithoutWritingItsBit() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        LOST.markPending(prefs, true);
        final Link link = new Link();
        link.onSoundCfgRead(CONFIG, true);
        assertNull(link.write);
        assertEquals(Collections.singleton(LOST.key), F91KeplerSoundSwitch.pendingKeys(prefs));
    }
}
