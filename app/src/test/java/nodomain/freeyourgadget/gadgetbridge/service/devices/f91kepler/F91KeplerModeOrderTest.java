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
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.UUID_CHAR_MODE_ORDER;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerModes.PREF_MODES;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerModes.PREF_MODES_31;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.preference.Preference;

import com.mobeta.android.dslv.DragSortListPreference;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;

/**
 * Whose screen order survives a connect: the watch's until the list is edited in
 * the app, then the app's. The support class runs against a simulated watch.
 */
public class F91KeplerModeOrderTest extends TestBase {
    private static final String FW_31 = "3.3.7";
    private static final String FW_30 = "3.0.3";
    private static final String DEFAULT = "notif,timer,music,stopwatch,info,flashlight,findphone,ble,image";
    private static final byte[] DEFAULT_WIRE = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
    /** Set by another phone: timer, weather, notifications. */
    private static final byte[] FROM_OTHER_PHONE = {0, 2, 10, 1};

    private GBDevice device;
    private SharedPreferences prefs;
    /** The order the watch holds; it outlives a connection. */
    private byte[] onWatch;
    private int writes;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        device = new GBDevice("00:11:22:33:44:46", "F91 Kepler", null, null, DeviceType.F91_KEPLER);
        device.setFirmwareVersion(FW_31);
        device.setState(GBDevice.State.INITIALIZED);
        DBHelper.getDevice(device, daoSession);
        prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        prefs.edit().clear().apply();
        onWatch = FROM_OTHER_PHONE.clone();
        writes = 0;
    }

    /** One connection by a freshly started app. */
    private class Link extends F91KeplerSupport {
        final Queue<TransactionBuilder> queued = new ArrayDeque<>();
        final BluetoothGatt gatt = mock(BluetoothGatt.class);
        final BluetoothGattCharacteristic order = new BluetoothGattCharacteristic(UUID_CHAR_MODE_ORDER,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE);
        int readStatus = BluetoothGatt.GATT_SUCCESS;

        Link() {
            setContext(device, mock(BluetoothAdapter.class), app);
            ReflectionHelpers.setField(F91KeplerSupport.class, this, "connectedFw", device.getFirmwareVersion());
            when(gatt.writeCharacteristic(order)).thenAnswer(call -> {
                onWatch = order.getValue().clone();
                writes++;
                return true;
            });
            when(gatt.readCharacteristic(order)).thenAnswer(call ->
                    onCharacteristicRead(gatt, order, onWatch.clone(), readStatus));
        }

        @Override
        public BluetoothGattCharacteristic getCharacteristic(final UUID uuid) {
            return UUID_CHAR_MODE_ORDER.equals(uuid) ? order : null;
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

        void runQueued() {
            while (!queued.isEmpty()) {
                for (final BtLEAction action : queued.remove().getTransaction().getActions()) {
                    assertTrue(action.run(gatt));
                }
            }
        }

        Link sync() {
            restorePhoneOwnedConfig(device.getFirmwareVersion());
            return finish();
        }

        Link finish() {
            runQueued();
            shadowOf(Looper.getMainLooper()).idle();
            runQueued();
            return this;
        }
    }

    private Link connect() {
        return new Link().sync();
    }

    private void openSettings() {
        new F91KeplerCoordinator().getSupportedDeviceSpecificSettings(device);
    }

    /** On the settings screen, or by an app allowed to change the settings. */
    private void editInApp(final String key, final String list) {
        prefs.edit().putString(key, list).apply();
    }

    /** What the settings screen does on OK while the watch is away: its listener, then the stored list. */
    private void okOnScreen(final String list) {
        device.setState(GBDevice.State.NOT_CONNECTED);
        final DeviceSpecificSettingsHandler handler = mock(DeviceSpecificSettingsHandler.class);
        when(handler.getDevice()).thenReturn(device);
        new F91KeplerSettingsCustomizer().customizeSettings(handler, new Prefs(prefs), null);
        final ArgumentCaptor<Preference.OnPreferenceChangeListener> listener =
                ArgumentCaptor.forClass(Preference.OnPreferenceChangeListener.class);
        verify(handler).addPreferenceHandlerFor(eq(PREF_MODES_31), listener.capture());
        assertTrue(listener.getValue().onPreferenceChange(mock(Preference.class),
                DragSortListPreference.decodeValue(list)));
        editInApp(PREF_MODES_31, list);
        device.setState(GBDevice.State.INITIALIZED);
    }

    private void assertInApp(final String list) {
        assertEquals(list, prefs.getString(PREF_MODES_31, null));
    }

    @Test
    public void neverEditedTakesOverTheWatchsOrder() {
        connect();
        assertArrayEquals(FROM_OTHER_PHONE, onWatch);
        assertEquals(0, writes);
        assertInApp("timer,weather,notif");

        // and again after another phone changed it
        onWatch = new byte[]{0, 3};
        connect();
        assertEquals(0, writes);
        assertInApp("music");
    }

    @Test
    public void openingTheSettingsIsNotAnEdit() {
        openSettings();
        assertInApp(DEFAULT);
        connect();
        assertArrayEquals(FROM_OTHER_PHONE, onWatch);
        assertInApp("timer,weather,notif");
    }

    @Test
    public void editedIsWrittenOnEveryConnectAlsoToAResetWatch() {
        connect();
        editInApp(PREF_MODES_31, "image,notif");
        connect();                                  // edited while away
        assertArrayEquals(new byte[]{0, 9, 1}, onWatch);

        onWatch = DEFAULT_WIRE.clone();             // reset
        connect();
        assertArrayEquals(new byte[]{0, 9, 1}, onWatch);
        assertInApp("image,notif");
    }

    @Test
    public void editedBackToTheDefaultIsStillWritten() {
        connect();
        editInApp(PREF_MODES_31, DEFAULT);
        connect();
        assertArrayEquals(DEFAULT_WIRE, onWatch);
    }

    @Test
    public void editedWhileConnectedIsSentAtOnce() {
        final Link link = connect();
        editInApp(PREF_MODES_31, "ble");
        link.onSendConfiguration(PREF_MODES_31);
        link.finish();
        assertArrayEquals(new byte[]{0, 8}, onWatch);
    }

    /** OK in the list dialog sends the list even if nothing was changed. */
    @Test
    public void okWithoutAChangeIsNotAnEdit() {
        final Link link = new Link();
        openSettings();
        link.onSendConfiguration(PREF_MODES_31);    // before the watch's order was read
        link.sync();
        link.onSendConfiguration(PREF_MODES_31);
        link.finish();
        assertEquals(0, writes);
        assertInApp("timer,weather,notif");
    }

    /** The nine-mode dialog was opened before the watch reported 3.1. */
    @Test
    public void anEditOfTheOtherListIsNotSent() {
        final Link link = new Link();
        editInApp(PREF_MODES, "music");
        editInApp(PREF_MODES_31, "image");
        link.onSendConfiguration(PREF_MODES);
        link.finish();
        assertEquals(0, writes);
    }

    @Test
    public void anEditUndoneWhileAwayIsStillAnEdit() {
        connect();
        okOnScreen("music");
        okOnScreen("timer,weather,notif");          // as taken over
        onWatch = DEFAULT_WIRE.clone();             // reset
        connect();
        assertArrayEquals(FROM_OTHER_PHONE, onWatch);
    }

    @Test
    public void okWithoutAChangeWhileAwayIsNotAnEdit() {
        connect();
        okOnScreen("timer,weather,notif");
        onWatch = new byte[]{0, 3};
        connect();
        assertEquals(0, writes);
        assertInApp("music");
    }

    @Test
    public void anAppUpdateKeepsAnEditedOrder() {
        prefs.edit().putString(PREF_MODES, DEFAULT).putString(PREF_MODES_31, "weather,timer").apply();
        connect();
        assertArrayEquals(new byte[]{0, 10, 2}, onWatch);
        assertInApp("weather,timer");
    }

    @Test
    public void anAppUpdateWithTheDefaultTakesOverTheWatchsOrder() {
        prefs.edit().putString(PREF_MODES, DEFAULT).putString(PREF_MODES_31, DEFAULT).apply();
        connect();
        assertArrayEquals(FROM_OTHER_PHONE, onWatch);
        assertInApp("timer,weather,notif");
    }

    @Test
    public void a30WatchFillsTheNineList() {
        device.setFirmwareVersion(FW_30);
        onWatch = new byte[]{0, 5, 1};
        connect();
        assertArrayEquals(new byte[]{0, 5, 1}, onWatch);
        assertEquals("info,notif", prefs.getString(PREF_MODES, null));
        assertInApp(DEFAULT);
    }

    @Test
    public void aFailedOrEmptyReadChangesNothing() {
        final Link link = new Link();
        link.readStatus = BluetoothGatt.GATT_FAILURE;
        link.sync();
        assertInApp(DEFAULT);

        onWatch = new byte[0];
        connect();
        assertInApp(DEFAULT);
        assertEquals(0, writes);
    }

    @Test
    public void aScreenTheAppDoesNotKnowIsLeftOutAndTheWatchKeepsIt() {
        onWatch = new byte[]{0, 14, 2};
        connect();
        assertInApp("timer");
        assertArrayEquals(new byte[]{0, 14, 2}, onWatch);
    }

    @Test
    public void anEditWhileTheReadIsRunningWins() {
        final Link link = new Link();
        link.restorePhoneOwnedConfig(FW_31);
        link.runQueued();                           // answered, not taken over yet
        editInApp(PREF_MODES_31, "music");
        link.finish();
        assertInApp("music");
    }

    @Test
    public void setSettingsAgainFollowsTheSameRule() {
        final String again = F91KeplerConstants.PREF_TRANSFER_RETRY_PREFIX + "SETTINGS";
        final Link link = new Link();
        link.onSendConfiguration(again);
        link.finish();
        assertEquals(0, writes);
        assertInApp("timer,weather,notif");

        editInApp(PREF_MODES_31, "music");
        link.onSendConfiguration(again);
        link.finish();
        assertArrayEquals(new byte[]{0, 3}, onWatch);
    }

    @Test
    public void anOpenSettingsScreenShowsTheOrderTakenOver() {
        openSettings();
        final DragSortListPreference list = new DragSortListPreference(app, null);
        list.setValue(DEFAULT);
        final DeviceSpecificSettingsHandler handler = mock(DeviceSpecificSettingsHandler.class);
        when(handler.getDevice()).thenReturn(device);
        when(handler.findPreference(any())).thenAnswer(call ->
                PREF_MODES_31.equals(call.getArgument(0)) ? list : null);
        connect();
        new F91KeplerSettingsCustomizer().onDeviceChanged(handler);
        assertEquals("timer,weather,notif", list.getValue());
    }
}
