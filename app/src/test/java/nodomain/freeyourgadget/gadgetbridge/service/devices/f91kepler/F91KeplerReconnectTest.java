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
import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerCoordinator;
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.amazfitbip.AmazfitBipSupport;
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = GBTestApplication.class)
public class F91KeplerReconnectTest {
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
