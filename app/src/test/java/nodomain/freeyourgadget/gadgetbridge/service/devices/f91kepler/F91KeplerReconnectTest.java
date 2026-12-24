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

import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.BIT_TEXT;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.UUID_CHAR_NOTIFICATION_BAR;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.UUID_CHAR_NOTIFICATION_ENTRY;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import android.app.Notification;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.service.notification.StatusBarNotification;

import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerCoordinator;
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.amazfitbip.AmazfitBipSupport;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class F91KeplerReconnectTest extends TestBase {
    private final F91KeplerCoordinator coordinator = new F91KeplerCoordinator();

    private F91KeplerSupport connect(final String address, final TransactionBuilder writes) {
        final GBDevice watch = mock(GBDevice.class);
        when(watch.getAddress()).thenReturn(address);
        when(watch.isInitialized()).thenReturn(true);
        final F91KeplerSupport support = spy((F91KeplerSupport) coordinator.createDeviceSupport(watch));
        doReturn(watch).when(support).getDevice();
        doReturn(writes).when(support).createTransactionBuilder(anyString());
        return support;
    }

    private NotificationSpec message() {
        final NotificationSpec message = new NotificationSpec();
        message.setSourceName("Chat");
        message.setSender("Sam");
        message.setKey("chat-key");
        return message;
    }

    private void verifyMessage(final TransactionBuilder writes) {
        verify(writes).write(UUID_CHAR_NOTIFICATION_BAR, (byte) BIT_TEXT);
        verify(writes).write(UUID_CHAR_NOTIFICATION_ENTRY, F91KeplerProtocol.notificationEntry(0, 1, "Chat", "Sam"));
    }

    private void verifyEmpty(final TransactionBuilder writes) {
        verify(writes).write(UUID_CHAR_NOTIFICATION_BAR, (byte) 0);
        verify(writes).write(UUID_CHAR_NOTIFICATION_ENTRY, F91KeplerProtocol.notificationEntry(0, 0, "", ""));
    }

    @Test
    public void reconnectRestoresOnlyMessagesStillInThePhoneShadeForThatWatch() {
        final NotificationSpec message = message();
        try (MockedStatic<NotificationListener> phone = mockStatic(NotificationListener.class)) {
            phone.when(() -> NotificationListener.isPostedNotification(message.getId())).thenReturn(true);
            phone.when(() -> NotificationListener.isPostedByRunningListener(message.getId())).thenReturn(true);
            phone.when(() -> NotificationListener.isNotificationActive(message.getId())).thenReturn(true);

            final F91KeplerSupport first = connect("watch-a", mock(TransactionBuilder.class));
            first.onNotification(message);
            first.dispose();

            final TransactionBuilder otherWrites = mock(TransactionBuilder.class);
            final F91KeplerSupport other = connect("watch-b", otherWrites);
            other.restoreNotifications(otherWrites);
            verifyEmpty(otherWrites);
            other.dispose();

            final TransactionBuilder restoredWrites = mock(TransactionBuilder.class);
            final F91KeplerSupport restored = connect("watch-a", restoredWrites);
            restored.restoreNotifications(restoredWrites);
            verifyMessage(restoredWrites);
            restored.dispose();

            phone.when(() -> NotificationListener.isNotificationActive(message.getId())).thenReturn(false);
            final TransactionBuilder dismissedWrites = mock(TransactionBuilder.class);
            final F91KeplerSupport afterDismissal = connect("watch-a", dismissedWrites);
            afterDismissal.restoreNotifications(dismissedWrites);
            verifyEmpty(dismissedWrites);
            afterDismissal.dispose();
        }
    }

    /** The listener skips some removals, for example outside the notification times. */
    @Test
    public void reconnectDropsAMessageGoneFromTheShadeThatTheListenerStillCountsAsActive() {
        final NotificationSpec message = message();
        final StatusBarNotification shown = mock(StatusBarNotification.class);
        when(shown.getKey()).thenReturn(message.getKey());
        final NotificationListener listener = mock(NotificationListener.class);
        when(listener.getActiveNotifications()).thenReturn(new StatusBarNotification[]{shown});
        try (MockedStatic<NotificationListener> phone = mockStatic(NotificationListener.class)) {
            phone.when(NotificationListener::getRunning).thenReturn(listener);
            phone.when(() -> NotificationListener.isPostedNotification(message.getId())).thenReturn(true);
            phone.when(() -> NotificationListener.isPostedByRunningListener(message.getId())).thenReturn(true);
            phone.when(() -> NotificationListener.isNotificationActive(message.getId())).thenReturn(true);

            final F91KeplerSupport first = connect("watch-a", mock(TransactionBuilder.class));
            first.onNotification(message);
            first.dispose();

            final TransactionBuilder shownWrites = mock(TransactionBuilder.class);
            final F91KeplerSupport whileShown = connect("watch-a", shownWrites);
            whileShown.restoreNotifications(shownWrites);
            verifyMessage(shownWrites);
            whileShown.dispose();

            when(listener.getActiveNotifications()).thenReturn(new StatusBarNotification[0]);
            final TransactionBuilder dismissedWrites = mock(TransactionBuilder.class);
            final F91KeplerSupport afterDismissal = connect("watch-a", dismissedWrites);
            afterDismissal.restoreNotifications(dismissedWrites);
            verifyEmpty(dismissedWrites);
            afterDismissal.dispose();
        }
    }

    /** The real listener, with a phone shade the test controls. */
    public static class PhoneListener extends NotificationListener {
        final List<StatusBarNotification> shade = new ArrayList<>();
        private long clock = 1_000_000L;

        @Override
        public StatusBarNotification[] getActiveNotifications() {
            return shade.toArray(new StatusBarNotification[0]);
        }

        StatusBarNotification post(final String key, final String sender) {
            return post(key, sender, clock + 1000);
        }

        StatusBarNotification post(final String key, final String sender, final long postTime) {
            clock += 1000;
            final Notification notification = new Notification.Builder(GBApplication.getContext())
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(sender)
                    .setContentText("Hello")
                    .setWhen(clock)
                    .build();
            final StatusBarNotification posted = mock(StatusBarNotification.class);
            when(posted.getKey()).thenReturn(key);
            when(posted.getPostTime()).thenReturn(postTime);
            when(posted.getPackageName()).thenReturn("org.example.chat");
            when(posted.getNotification()).thenReturn(notification);
            shade.add(posted);
            onNotificationPosted(posted);
            return posted;
        }

        void dismiss(final StatusBarNotification shown) {
            shade.remove(shown);
            onNotificationRemoved(shown);
        }
    }

    private interface PhoneSteps {
        void run(PhoneListener phone, StatusBarNotification sam);
    }

    /** Sam's message reaches the watch, the steps run while the watch is away, then it reconnects. */
    private TransactionBuilder reconnectAfter(final PhoneSteps whileAway) {
        GBApplication.getPrefs().getPreferences().edit()
                .putBoolean("notifications_generic_whenscreenon", true).commit();
        final DeviceService before = GBApplication.deviceService();
        final List<NotificationSpec> forwarded = new ArrayList<>();
        final DeviceService devices = mock(DeviceService.class);
        doAnswer(call -> forwarded.add(call.getArgument(0))).when(devices).onNotification(any());
        ReflectionHelpers.setStaticField(GBApplication.class, "deviceService", devices);
        final ServiceController<PhoneListener> service = Robolectric.buildService(PhoneListener.class).create();
        try (MockedStatic<DeviceCommunicationService> running = mockStatic(DeviceCommunicationService.class)) {
            running.when(() -> DeviceCommunicationService.isRunning(any())).thenReturn(true);
            final PhoneListener phone = service.get();
            final StatusBarNotification sam = phone.post("chat-key", "Sam");
            assertEquals(1, forwarded.size());
            final F91KeplerSupport first = connect("watch-a", mock(TransactionBuilder.class));
            first.onNotification(forwarded.get(0));
            first.dispose();

            whileAway.run(phone, sam);

            final TransactionBuilder writes = mock(TransactionBuilder.class);
            final F91KeplerSupport reconnected = connect("watch-a", writes);
            reconnected.restoreNotifications(writes);
            reconnected.dispose();
            return writes;
        } finally {
            service.destroy();
            ReflectionHelpers.setStaticField(GBApplication.class, "deviceService", before);
        }
    }

    @Test
    public void anOpenMessageSurvives128NewerNotifications() {
        final TransactionBuilder writes = reconnectAfter((phone, sam) -> {
            StatusBarNotification newest = null;
            for (int i = 0; i < 128; i++) {
                newest = phone.post("other-" + i, "Other");
            }
            phone.dismiss(newest);
        });
        verify(writes).write(UUID_CHAR_NOTIFICATION_BAR, (byte) BIT_TEXT);
        verify(writes).write(UUID_CHAR_NOTIFICATION_ENTRY, F91KeplerProtocol.notificationEntry(0, 1, "", "Sam"));
    }

    @Test
    public void aDismissedMessageStaysGoneWhenTheAppUsesItsKeyForAnotherSender() {
        final TransactionBuilder writes = reconnectAfter((phone, sam) -> {
            final LocalTime now = LocalTime.now();
            final DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm");
            GBApplication.getPrefs().getPreferences().edit()
                    .putBoolean("notification_times_enabled", true)
                    .putString("notification_times_start", now.plusHours(2).format(time))
                    .putString("notification_times_end", now.plusHours(3).format(time)).commit();
            phone.dismiss(sam);   // outside the notification times: the listener tells no watch
            GBApplication.getPrefs().getPreferences().edit()
                    .putBoolean("notification_times_enabled", false).commit();
            phone.post(sam.getKey(), "Lee");
        });
        verifyEmpty(writes);
    }

    @Test
    public void aDismissedMessageStaysGoneAfterItsKeyWasReusedAnd255MoreCameAndWent() {
        final TransactionBuilder writes = reconnectAfter((phone, sam) -> {
            phone.dismiss(sam);
            phone.post(sam.getKey(), "Lee");
            for (int i = 0; i < 255; i++) {
                phone.dismiss(phone.post("other-" + i, "Other"));
            }
        });
        verifyEmpty(writes);
    }

    @Test
    public void aConnectedWatchIsToldOfADismissalEvenIfAnotherWasPostedInTheSameMillisecond() {
        reconnectAfter((phone, sam) -> {
            final GBDevice connected = mock(GBDevice.class);
            when(connected.getAddress()).thenReturn("watch-b");
            when(connected.isInitialized()).thenReturn(true);
            final DeviceService devices = GBApplication.deviceService();
            final DeviceService toConnected = mock(DeviceService.class);
            when(devices.forDevice(connected)).thenReturn(toConnected);
            final DeviceManager manager = GBApplication.app().getDeviceManager();
            final List<GBDevice> before = manager.getSelectedDevices();
            ReflectionHelpers.setField(manager, "selectedDevices", List.of(connected));
            try {
                phone.post("open", "Ann", 5_000_000L);
                final StatusBarNotification dismissed = phone.post("dismissed", "Bob", 5_000_000L);
                final ArgumentCaptor<NotificationSpec> specs = ArgumentCaptor.forClass(NotificationSpec.class);
                verify(devices, times(3)).onNotification(specs.capture());
                phone.dismiss(dismissed);
                verify(toConnected).onDeleteNotification(specs.getValue().getId());
                verifyNoMoreInteractions(toConnected);
            } finally {
                ReflectionHelpers.setField(manager, "selectedDevices", before);
            }
        });
    }

    /** Runs the real connect setup and keeps the last value written to each notification characteristic. */
    private static class SetupLink extends F91KeplerSupport {
        final Map<UUID, BluetoothGattCharacteristic> characteristics = new HashMap<>();
        final Map<UUID, byte[]> watch = new HashMap<>();
        final Queue<TransactionBuilder> queued = new ArrayDeque<>();
        final BluetoothGatt gatt = mock(BluetoothGatt.class);
        GBDevice.State state = GBDevice.State.CONNECTED;

        SetupLink(final F91KeplerNotificationState notifications, final String address) {
            super(notifications);
            for (final UUID uuid : new UUID[]{UUID_CHAR_NOTIFICATION_BAR, UUID_CHAR_NOTIFICATION_ENTRY}) {
                characteristics.put(uuid, new BluetoothGattCharacteristic(uuid,
                        BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
            }
            when(gatt.writeCharacteristic(any())).thenAnswer(call -> {
                final BluetoothGattCharacteristic written = call.getArgument(0);
                watch.put(written.getUuid(), written.getValue().clone());
                return true;
            });
            final GBDevice device = mock(GBDevice.class);
            when(device.getAddress()).thenReturn(address);
            when(device.isInitialized()).thenAnswer(call -> state == GBDevice.State.INITIALIZED);
            doAnswer(call -> {
                state = call.getArgument(0);
                return null;
            }).when(device).setUpdateState(any(GBDevice.State.class), any());
            setContext(device, mock(BluetoothAdapter.class), GBApplication.getContext());
        }

        @Override
        public BluetoothGattCharacteristic getCharacteristic(final UUID uuid) {
            return characteristics.get(uuid);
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

        void run(final TransactionBuilder transaction) {
            for (final BtLEAction action : transaction.getTransaction().getActions()) {
                if (!action.run(gatt)) {
                    return;   // as the queue does
                }
            }
        }

        void runQueued() {
            ShadowLooper.idleMainLooper();
            while (!queued.isEmpty()) {
                run(queued.remove());
                ShadowLooper.idleMainLooper();
            }
        }
    }

    @Test
    public void aMessageDismissedWhileTheWatchIsBeingSetUpLeavesNoMark() {
        final String address = "watch-a";
        GBApplication.getDeviceSpecificSharedPrefs(address).edit()
                .putBoolean(F91KeplerConstants.PREF_NAME_MIGRATED, true)
                .putBoolean(F91KeplerConstants.PREF_IMAGE_GAVE_UP, true)   // no stored picture to check
                .commit();
        final NotificationSpec message = message();
        try (MockedStatic<NotificationListener> phone = mockStatic(NotificationListener.class)) {
            phone.when(() -> NotificationListener.isPostedNotification(message.getId())).thenReturn(true);
            phone.when(() -> NotificationListener.isPostedByRunningListener(message.getId())).thenReturn(true);
            phone.when(() -> NotificationListener.isNotificationActive(message.getId())).thenReturn(true);
            final F91KeplerNotificationState notifications = new F91KeplerNotificationState();
            notifications.add(message.getId(), F91KeplerNotificationTracker.Category.TEXT, message.getKey(), 0,
                    "Chat", "Sam");

            final SetupLink kept = new SetupLink(notifications, address);
            kept.run(kept.initializeDevice(kept.createTransactionBuilder("setup")));
            kept.runQueued();
            assertEquals(GBDevice.State.INITIALIZED, kept.state);
            assertArrayEquals(new byte[]{(byte) BIT_TEXT}, kept.watch.get(UUID_CHAR_NOTIFICATION_BAR));
            assertArrayEquals(F91KeplerProtocol.notificationEntry(0, 1, "Chat", "Sam"),
                    kept.watch.get(UUID_CHAR_NOTIFICATION_ENTRY));
            kept.dispose();

            final SetupLink link = new SetupLink(notifications, address);
            final TransactionBuilder setup = link.initializeDevice(link.createTransactionBuilder("setup"));
            // The listener records this, but tells no watch that is not initialized yet.
            phone.when(() -> NotificationListener.isNotificationActive(message.getId())).thenReturn(false);
            link.run(setup);
            link.runQueued();
            assertEquals(GBDevice.State.INITIALIZED, link.state);
            assertArrayEquals(new byte[]{0}, link.watch.get(UUID_CHAR_NOTIFICATION_BAR));
            assertArrayEquals(F91KeplerProtocol.notificationEntry(0, 0, "", ""),
                    link.watch.get(UUID_CHAR_NOTIFICATION_ENTRY));
            link.dispose();
        }
    }

    @Test
    public void reconnectResumesExpiryAtTheOriginalAge() {
        final F91KeplerSupport first = connect("watch-a", mock(TransactionBuilder.class));
        first.onNotification(message()); // no listener will report a dismissal
        first.dispose();
        ShadowSystemClock.advanceBy(Duration.ofHours(23));

        final TransactionBuilder expiryWrites = mock(TransactionBuilder.class);
        final F91KeplerSupport restored = connect("watch-a", expiryWrites);
        final TransactionBuilder initialWrites = mock(TransactionBuilder.class);
        restored.restoreNotifications(initialWrites);
        verifyMessage(initialWrites);

        ShadowLooper.idleMainLooper(1, TimeUnit.HOURS);
        verifyEmpty(expiryWrites);
        verify(expiryWrites).queue();
        restored.dispose();
    }

    @Test
    public void normalConnectWaitsLongerOnlyForKepler() {
        final F91KeplerSupport kepler = connect("watch-a", mock(TransactionBuilder.class));
        final AmazfitBipSupport bip = mock(AmazfitBipSupport.class, CALLS_REAL_METHODS);
        assertEquals(20_000L, kepler.getConnectTimeoutMillis(false));
        assertEquals(5_000L, bip.getConnectTimeoutMillis(false));
        assertEquals(45_000L, kepler.getConnectTimeoutMillis(true));
        assertEquals(45_000L, bip.getConnectTimeoutMillis(true));
        kepler.dispose();
    }
}
