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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.ALARM_SLOTS_31;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.ALERT_EVENT_ALARM;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_ALERT_ALARM;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.REC_ALARM;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.UUID_CHAR_ALERT_EVENT;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.UUID_CHAR_RECORD;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;

import org.junit.Before;
import org.junit.Test;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Queue;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerAlarms;
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * A one-shot that is off on the watch and on in the app: rung, or switched on
 * while the watch was away. The support class runs against a simulated watch.
 */
public class F91KeplerAlarmAwayTest extends TestBase {
    private static final String FIRMWARE = "3.3.7";
    private static final int SLOT = 3;
    private static final byte[] ON = {1, 6, 30, 0};
    private static final byte[] OFF = {0, 6, 30, 0};

    /** The alarm slots of one watch, and its alarms in the app. They outlive a connection. */
    private class Watch {
        final GBDevice device;
        final byte[][] slots = new byte[ALARM_SLOTS_31][4];

        Watch(final String address) {
            device = new GBDevice(address, "F91 Kepler", null, null, DeviceType.F91_KEPLER);
            device.setFirmwareVersion(FIRMWARE);
            device.setState(GBDevice.State.INITIALIZED);
            final long deviceId = DBHelper.getDevice(device, daoSession).getId();
            final long userId = DBHelper.getUser(daoSession).getId();
            for (int i = 0; i < ALARM_SLOTS_31; i++) {
                DBHelper.store(F91KeplerAlarms.create(deviceId, userId, i));
            }
        }

        Alarm inApp() {
            return DBHelper.getAlarms(device).get(SLOT);
        }

        void setInApp(final boolean on, final int hour, final int minute) {
            final Alarm alarm = inApp();
            alarm.setEnabled(on);
            alarm.setHour(hour);
            alarm.setMinute(minute);
            DBHelper.store(alarm);
        }

        void switchInApp(final boolean on) {
            setInApp(on, 6, 30);
        }

        /** A one-shot switches itself off as it fires. */
        void ring() {
            assertEquals("only an alarm that is on can ring", 1, slots[SLOT][0]);
            slots[SLOT][0] = 0;
        }

        /** A new connection by a freshly started app, up to the end of the alarm sync. */
        Link connect() {
            final Link link = new Link(this);
            link.readAlarmSlots(true, false);
            assertTrue(link.runQueued());
            return link;
        }
    }

    private class Link extends F91KeplerSupport {
        final Queue<TransactionBuilder> queued = new ArrayDeque<>();
        final BluetoothGatt gatt = mock(BluetoothGatt.class);
        final BluetoothGattCharacteristic record = new BluetoothGattCharacteristic(UUID_CHAR_RECORD,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE);
        /** The link is lost at the write to this slot. */
        int lostAtSlot = -1;

        Link(final Watch watch) {
            setContext(watch.device, mock(BluetoothAdapter.class), app);
            ReflectionHelpers.setField(F91KeplerSupport.class, this, "connectedFw", FIRMWARE);
            when(gatt.writeCharacteristic(record)).thenAnswer(call -> {
                final byte[] frame = record.getValue();
                assertEquals(REC_ALARM, frame[0]);
                if (frame.length == 2) {
                    return true;    // select for the read that follows
                }
                if (frame[1] == lostAtSlot) {
                    return false;
                }
                watch.slots[frame[1]] = Arrays.copyOfRange(frame, 2, frame.length);
                return true;
            });
            when(gatt.readCharacteristic(record)).thenAnswer(call -> {
                final int slot = record.getValue()[1];
                return onCharacteristicRead(gatt, record,
                        F91KeplerProtocol.record(REC_ALARM, slot, watch.slots[slot]),
                        BluetoothGatt.GATT_SUCCESS);
            });
        }

        @Override
        public BluetoothGattCharacteristic getCharacteristic(final UUID uuid) {
            return UUID_CHAR_RECORD.equals(uuid) ? record : null;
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

        /** Like the real queue, a transaction stops at the first action that fails. */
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

        /** The watch reports that an alarm rings. */
        void alert() {
            GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                    .putBoolean(PREF_ALERT_ALARM, false).apply();
            onCharacteristicChanged(gatt, new BluetoothGattCharacteristic(UUID_CHAR_ALERT_EVENT,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0), new byte[]{ALERT_EVENT_ALARM});
        }

        void leaveAlarmScreen() {
            onSetAlarms(new ArrayList<>(DBHelper.getAlarms(getDevice())));
        }
    }

    private Watch watch;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        watch = new Watch("00:11:22:33:44:01");
    }

    private static void assertAlarm(final boolean on, final Watch watch) {
        assertEquals("in the app", on, watch.inApp().getEnabled());
        assertArrayEquals("on the watch", on ? ON : OFF, watch.slots[SLOT]);
    }

    @Test
    public void switchedOnWhileAwayStaysOnAndIsSent() {
        watch.switchInApp(false);
        watch.connect();
        assertAlarm(false, watch);

        watch.switchInApp(true);
        watch.connect();
        assertAlarm(true, watch);
    }

    @Test
    public void rungWhileAwayIsSwitchedOffInTheApp() {
        watch.switchInApp(true);
        watch.connect();
        watch.ring();

        watch.connect();
        assertAlarm(false, watch);
    }

    @Test
    public void switchedOnAgainAfterItRangStaysOn() {
        watch.switchInApp(true);
        final Link link = watch.connect();
        watch.ring();
        link.readAlarmSlots(false, true);
        assertTrue(link.runQueued());
        assertAlarm(false, watch);

        watch.switchInApp(true);
        watch.connect();
        assertAlarm(true, watch);
        // and the second ring counts again
        watch.ring();
        watch.connect();
        assertAlarm(false, watch);
    }

    /** The ring was missed: the app still showed the alarm on, so it is switched off and on for the next day. */
    @Test
    public void switchedOffAndOnAgainAfterAMissedRingStaysOn() {
        watch.switchInApp(true);
        watch.connect();
        watch.ring();
        watch.switchInApp(false);
        watch.switchInApp(true);

        watch.connect();
        assertAlarm(true, watch);
    }

    /** Leaving the alarm editor stores the alarm even if nothing was changed. */
    @Test
    public void storedWithoutAChangeIsStillSwitchedOffOnceItRang() {
        watch.switchInApp(true);
        watch.connect();
        watch.ring();
        watch.switchInApp(true);

        watch.connect();
        assertAlarm(false, watch);
    }

    /** A one-shot set to the current minute, taken by the watch, that rings now. */
    private Link ringNow(final int hm) {
        watch.setInApp(true, hm / 60, hm % 60);
        final Link link = watch.connect();
        watch.ring();
        link.alert();
        return link;
    }

    /** The current minute of the day; it does not end before the test is over. */
    private static int thisMinute() throws InterruptedException {
        while (Calendar.getInstance().get(Calendar.SECOND) >= 55) {
            Thread.sleep(100);
        }
        final Calendar now = Calendar.getInstance();
        return now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
    }

    private void assertSwitched(final boolean on) {
        assertEquals("in the app", on, watch.inApp().getEnabled());
        assertEquals("on the watch", on ? 1 : 0, watch.slots[SLOT][0]);
    }

    /** The alarm screen sends its list as the ring closes it, and the link drops before the write. */
    @Test
    public void switchedOnAgainAfterTheRingClosedTheAlarmScreenStaysOn() throws Exception {
        final int hm = thisMinute();
        final Link link = ringNow(hm);
        link.leaveAlarmScreen();
        assertFalse(watch.inApp().getEnabled());

        watch.setInApp(true, hm / 60, hm % 60);
        watch.connect();
        assertSwitched(true);
    }

    /** The read-back was faster than the alarm screen, whose list still has the rung alarm on. */
    @Test
    public void aListOlderThanTheReadBackDoesNotArmTheRungAlarm() throws Exception {
        final Link link = ringNow(thisMinute());
        final ArrayList<Alarm> old = new ArrayList<>(DBHelper.getAlarms(watch.device));
        assertTrue(link.runQueued());
        assertSwitched(false);

        link.onSetAlarms(old);
        assertTrue(link.runQueued());
        assertSwitched(false);
    }

    /** The same with the alarm editor, which stores its old copy as the ring closes it. */
    @Test
    public void anEditorOlderThanTheReadBackDoesNotArmTheRungAlarm() throws Exception {
        final Link link = ringNow(thisMinute());
        final Alarm old = watch.inApp();
        assertTrue(link.runQueued());
        assertSwitched(false);

        DBHelper.store(old);
        link.leaveAlarmScreen();
        assertTrue(link.runQueued());
        assertSwitched(false);
    }

    /** Another slot rings at the minute of an alarm that was switched on but not sent yet. */
    @Test
    public void switchedOnForTheMinuteAnotherSlotRingsStaysOn() throws Exception {
        final int hm = thisMinute();
        watch.setInApp(false, hm / 60, hm % 60);
        final Link link = watch.connect();
        watch.setInApp(true, hm / 60, hm % 60);
        link.alert();

        // also when the alarm screen is left a second time during the ring
        for (int i = 0; i < 2; i++) {
            link.leaveAlarmScreen();
            assertTrue(link.runQueued());
            assertSwitched(true);
        }
    }

    /** The alarm screen stores a switch at once and sends it when it is left. */
    @Test
    public void switchedOnWhileAnotherAlarmRingsStaysOn() {
        watch.switchInApp(false);
        final Link link = watch.connect();
        watch.switchInApp(true);
        link.readAlarmSlots(false, true);
        assertTrue(link.runQueued());
        assertTrue(watch.inApp().getEnabled());

        link.leaveAlarmScreen();
        assertTrue(link.runQueued());
        assertAlarm(true, watch);
    }

    @Test
    public void aWriteTheWatchDidNotAcceptCountsAsNotSent() {
        watch.switchInApp(false);
        final Link link = watch.connect();
        watch.switchInApp(true);
        link.lostAtSlot = SLOT;
        link.leaveAlarmScreen();
        assertFalse(link.runQueued());
        assertArrayEquals(OFF, watch.slots[SLOT]);

        watch.connect();
        assertAlarm(true, watch);
    }

    /** Each slot counts on its own: the ones before the drop did reach the watch. */
    @Test
    public void aSlotAcceptedBeforeTheLinkWasLostCounts() {
        watch.switchInApp(false);
        final Link link = watch.connect();
        watch.switchInApp(true);
        link.lostAtSlot = SLOT + 1;
        link.leaveAlarmScreen();
        assertFalse(link.runQueued());
        watch.ring();

        watch.connect();
        assertAlarm(false, watch);
    }

    /** The first connect after the app update: an extra ring is better than a missed one. */
    @Test
    public void withoutARecordTheAlarmStaysOn() {
        watch.slots[SLOT] = OFF.clone();
        watch.switchInApp(true);
        watch.connect();
        assertAlarm(true, watch);
    }

    @Test
    public void eachWatchHasItsOwnRecord() {
        final Watch other = new Watch("00:11:22:33:44:02");
        watch.switchInApp(true);
        watch.connect();
        other.switchInApp(false);
        other.connect();

        watch.ring();
        other.switchInApp(true);
        watch.connect();
        other.connect();
        assertAlarm(false, watch);
        assertAlarm(true, other);
    }
}
