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
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerAlarms;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerSoundSwitch;
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.ALERT_EVENT_ALARM;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.EVENT_HOURLY_CHIME;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_ALERT_ALARM;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_CHIME_TONE;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_CHIME_TONE_DIRTY;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_DIRTY_KEYS;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_SNOOZE;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_SNOOZE_DIRTY;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_TRANSFER_RETRY_PREFIX;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.REC_ALARM;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.REC_ALARM_SOUND;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.REC_EVENT_TONE;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.REC_SOUND_CFG;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.REC_SOUND_PLAY;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.TONE_CHIME_DEFAULT;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.UUID_CHAR_ALERT_EVENT;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

public class F91KeplerSoundSwitchTest extends TestBase {
    private static final String WATCH = "sound-test";
    // Quiet hours on, mute off. The remaining bytes must survive a switch write.
    private static final byte[] CONFIG = {2, 1, 21, 30, 7, 45};

    private class Link extends F91KeplerSupport {
        final BluetoothGattCharacteristic record = new BluetoothGattCharacteristic(UUID_CHAR_RECORD,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE);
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

    /** Run queued transactions against the simulated watch records. */
    private class RetryLink extends Link {
        final Queue<TransactionBuilder> queued = new ArrayDeque<>();
        final BluetoothGatt gatt = mock(BluetoothGatt.class);
        final byte[] snoozes = {1, 5, 9, 15, 30};
        byte[] soundConfig = F91KeplerProtocol.record(REC_SOUND_CFG, 0, CONFIG);
        int chimeTone = TONE_CHIME_DEFAULT;
        int alarmSlotsRead;
        int alarmSlotsWritten;
        int rejectSlot = -1;
        byte[] refusedSelect;   // Android does not even start this one: no callback

        RetryLink() {
            when(getDevice().isInitialized()).thenReturn(true);
            ReflectionHelpers.setField(this, "connectedFw", "3.2.0");

            when(gatt.writeCharacteristic(record)).thenAnswer(call -> {
                final byte[] frame = record.getValue();
                if (frame.length == 2) {
                    return !Arrays.equals(frame, refusedSelect); // Select for the following read.
                }
                if (frame[1] == rejectSlot) {
                    return false;
                }
                if (frame[0] == REC_ALARM) {
                    alarmSlotsWritten++;
                    return true;
                }
                if (frame[0] == REC_SOUND_CFG) {
                    soundConfig = frame.clone();
                } else if (frame[0] == REC_ALARM_SOUND) {
                    snoozes[frame[1]] = frame[3];
                } else if (frame[0] == REC_EVENT_TONE) {
                    assertEquals(EVENT_HOURLY_CHIME, frame[1]);
                    chimeTone = frame[2];
                } else {
                    assertEquals(REC_SOUND_PLAY, frame[0]);
                }
                return true;
            });
            when(gatt.readCharacteristic(record)).thenAnswer(call -> {
                final byte[] select = record.getValue();
                final byte slot = select[1];
                final byte[] reply;
                switch (select[0]) {
                    case REC_ALARM:
                        assertEquals(alarmSlotsRead, slot);
                        alarmSlotsRead++;
                        reply = new byte[]{REC_ALARM, slot, 0, 7, 30, 0};
                        break;
                    case REC_SOUND_CFG:
                        reply = soundConfig;
                        break;
                    case REC_EVENT_TONE:
                        reply = F91KeplerProtocol.eventTone(slot, chimeTone);
                        break;
                    default:
                        assertEquals(REC_ALARM_SOUND, select[0]);
                        reply = new byte[]{REC_ALARM_SOUND, slot, 0, snoozes[slot], 0};
                }
                return onCharacteristicRead(gatt, record, reply, BluetoothGatt.GATT_SUCCESS);
            });
        }

        @Override
        public TransactionBuilder createTransactionBuilder(final String name) {
            final TransactionBuilder builder = spy(super.createTransactionBuilder(name));
            doAnswer(call -> {
                queued.add(builder);
                return null;
            }).when(builder).queue();
            return builder;
        }

        boolean runQueued() {
            while (!queued.isEmpty()) {
                for (final BtLEAction action : queued.remove().getTransaction().getActions()) {
                    if (!action.run(gatt)) {
                        return false;
                    }
                }
            }
            return true;
        }

        /** As the Bluetooth queue does: a refused action ends only its own transaction. */
        void runAll() {
            while (!queued.isEmpty()) {
                runQueued();
            }
        }

        /** The watch rings an alarm, which starts a slot read. Runs it up to the first answer. */
        Iterator<BtLEAction> startAlarmSlotRead() {
            final DeviceCoordinator coordinator = mock(DeviceCoordinator.class);
            when(getDevice().getDeviceCoordinator()).thenReturn(coordinator);
            GBApplication.getDeviceSpecificSharedPrefs(WATCH).edit().putBoolean(PREF_ALERT_ALARM, false).apply();
            final BluetoothGattCharacteristic alert = new BluetoothGattCharacteristic(UUID_CHAR_ALERT_EVENT,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
            onCharacteristicChanged(gatt, alert, new byte[]{ALERT_EVENT_ALARM});
            final Iterator<BtLEAction> slots = queued.remove().getTransaction().getActions().iterator();
            while (alarmSlotsRead == 0) {
                assertTrue(slots.next().run(gatt));
            }
            return slots;
        }
    }

    @Test
    public void retrySendsMuteAndSnoozeAfterARefusedAlarmSlotRead() {
        final RetryLink link = new RetryLink();
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        final Iterator<BtLEAction> slots = link.startAlarmSlotRead();
        prefs.edit().putBoolean(MUTE.key, true).putString(PREF_SOUND_SNOOZE, "15").apply();
        link.onSendConfiguration(MUTE.key);
        link.onSendConfiguration(PREF_SOUND_SNOOZE);
        link.refusedSelect = F91KeplerProtocol.record(REC_ALARM, 1, new byte[0]);
        boolean started = true;
        while (started && slots.hasNext()) {
            started = slots.next().run(link.gatt);
        }
        assertFalse(started);
        assertEquals(1, link.alarmSlotsRead);
        link.runAll();

        link.onSendConfiguration(PREF_TRANSFER_RETRY_PREFIX + "SOUNDS");
        link.runAll();
        assertArrayEquals(new byte[]{REC_SOUND_CFG, 0, 3, 1, 21, 30, 7, 45}, link.soundConfig);
        assertArrayEquals(new byte[]{15, 15, 15, 15, 15}, link.snoozes);
        assertTrue(F91KeplerSoundSwitch.pendingKeys(prefs).isEmpty());
        assertFalse(prefs.getBoolean(PREF_SOUND_SNOOZE_DIRTY, false));
    }

    /** The watch may have rung a one-time alarm while away: only a full read can tell. */
    @Test
    public void aRefusedAlarmSlotReadOnConnectWritesNoAlarms() {
        final GBDevice device = new GBDevice(WATCH, "F91 Kepler", null, null, DeviceType.F91_KEPLER);
        device.setState(GBDevice.State.INITIALIZED);
        final Alarm once = F91KeplerAlarms.create(DBHelper.getDevice(device, daoSession).getId(),
                DBHelper.getUser(daoSession).getId(), 0);
        once.setEnabled(true);
        once.setRepetition(Alarm.ALARM_ONCE);
        DBHelper.store(once);

        final RetryLink refused = new RetryLink();
        refused.setContext(device, mock(BluetoothAdapter.class), app);
        refused.refusedSelect = F91KeplerProtocol.record(REC_ALARM, 1, new byte[0]);
        readAlarmSlotsOnConnect(refused);
        assertEquals(1, refused.alarmSlotsRead);
        assertEquals(0, refused.alarmSlotsWritten);

        final RetryLink answered = new RetryLink();
        answered.setContext(device, mock(BluetoothAdapter.class), app);
        readAlarmSlotsOnConnect(answered);
        assertEquals(5, answered.alarmSlotsWritten);
    }

    private static void readAlarmSlotsOnConnect(final RetryLink link) {
        ReflectionHelpers.callInstanceMethod(F91KeplerSupport.class, link, "readAlarmSlots",
                ReflectionHelpers.ClassParameter.from(boolean.class, true),
                ReflectionHelpers.ClassParameter.from(boolean.class, false));
        link.runAll();
    }

    @Test
    public void aRefusedSoundReadDoesNotHoldBackAnEditMadeDuringAnAlarmSlotRead() {
        final RetryLink link = new RetryLink();
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        prefs.edit().putBoolean(MUTE.key, true).apply();
        link.refusedSelect = F91KeplerProtocol.record(REC_SOUND_CFG, 0, new byte[0]);
        link.onSendConfiguration(MUTE.key);
        assertFalse(link.runQueued());
        link.refusedSelect = null;
        link.onSendConfiguration(MUTE.key);
        link.runAll();
        assertArrayEquals(new byte[]{REC_SOUND_CFG, 0, 3, 1, 21, 30, 7, 45}, link.soundConfig);

        final Iterator<BtLEAction> slots = link.startAlarmSlotRead();
        prefs.edit().putBoolean(MUTE.key, false).apply();
        link.onSendConfiguration(MUTE.key);
        slots.forEachRemaining(action -> assertTrue(action.run(link.gatt)));
        assertEquals(5, link.alarmSlotsRead);
        link.runAll();
        assertArrayEquals(F91KeplerProtocol.record(REC_SOUND_CFG, 0, CONFIG), link.soundConfig);
        assertTrue(F91KeplerSoundSwitch.pendingKeys(prefs).isEmpty());
    }

    @Test
    public void retryAfterFailedMuteWritePreservesFiveDifferentSnoozes() {
        final RetryLink link = new RetryLink();
        final byte[] original = link.snoozes.clone();
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        prefs.edit().putString(PREF_SOUND_SNOOZE, "9").putBoolean(MUTE.key, true).apply();
        link.onSendConfiguration(MUTE.key);
        link.rejectSlot = 0;
        assertFalse(link.runQueued());

        link.rejectSlot = -1;
        link.onSendConfiguration(PREF_TRANSFER_RETRY_PREFIX + "SOUNDS");
        assertTrue(link.runQueued());
        assertArrayEquals(new byte[]{REC_SOUND_CFG, 0, 3, 1, 21, 30, 7, 45}, link.soundConfig);
        assertArrayEquals(original, link.snoozes);
    }

    @Test
    public void retryDuringAlarmSlotReadWritesTheHourlyChimeAndPreservesSnoozes() {
        final RetryLink link = new RetryLink();
        ReflectionHelpers.setField(link, "connectedFw", "3.3.0");
        final byte[] original = link.snoozes.clone();
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        prefs.edit().putString(PREF_SOUND_CHIME_TONE, "5").apply();
        link.onSendConfiguration(PREF_SOUND_CHIME_TONE);
        link.rejectSlot = EVENT_HOURLY_CHIME;
        assertFalse(link.runQueued());
        assertEquals(TONE_CHIME_DEFAULT, link.chimeTone);
        assertTrue(prefs.getBoolean(PREF_SOUND_CHIME_TONE_DIRTY, false));

        link.rejectSlot = -1;
        assertTrue(link.runQueued()); // Play the preview from the original edit.
        final Iterator<BtLEAction> slots = link.startAlarmSlotRead();
        link.onSendConfiguration(PREF_TRANSFER_RETRY_PREFIX + "SOUNDS");
        slots.forEachRemaining(action -> assertTrue(action.run(link.gatt)));
        assertEquals(5, link.alarmSlotsRead);
        assertEquals(TONE_CHIME_DEFAULT, link.chimeTone);
        assertTrue(link.runQueued());
        assertEquals(5, link.chimeTone);
        assertFalse(prefs.getBoolean(PREF_SOUND_CHIME_TONE_DIRTY, false));
        assertArrayEquals(original, link.snoozes);
    }

    @Test
    public void retryFinishesAnExplicitSnoozeEditAfterTheLastWriteFails() {
        final RetryLink link = new RetryLink();
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(WATCH);
        prefs.edit().putString(PREF_SOUND_SNOOZE, "15").apply();
        link.onSendConfiguration(PREF_SOUND_SNOOZE);
        link.rejectSlot = 4;
        assertFalse(link.runQueued());
        assertArrayEquals(new byte[]{15, 15, 15, 15, 30}, link.snoozes);
        assertTrue(prefs.getBoolean(PREF_SOUND_SNOOZE_DIRTY, false));

        link.rejectSlot = -1;
        link.onSendConfiguration(PREF_TRANSFER_RETRY_PREFIX + "SOUNDS");
        assertTrue(link.runQueued());
        assertArrayEquals(new byte[]{15, 15, 15, 15, 15}, link.snoozes);
        assertFalse(prefs.getBoolean(PREF_SOUND_SNOOZE_DIRTY, false));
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
