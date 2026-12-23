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
    along with this program.  If not, see <http://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerCoordinator;

/**
 * One app-wide listener for Android's pairing results with a Kepler watch.
 *
 * Adding the watch from GB's discovery screen pairs before any
 * {@link F91KeplerSupport} exists, and a 3.3.7 watch outside its pairing
 * window refuses that pairing. A receiver owned by the support would miss it,
 * so this one is registered when the coordinator is created (before GB scans)
 * and feeds the per-watch {@link F91KeplerBondWatch}, which outlives supports.
 */
public final class F91KeplerBondReceiver extends BroadcastReceiver {
    private static final Logger LOG = LoggerFactory.getLogger(F91KeplerBondReceiver.class);

    /** Per watch address, so it outlives a support object re-created for a reconnect. */
    private static final Map<String, F91KeplerBondWatch> WATCHES = new ConcurrentHashMap<>();
    /** The live support's "check the press hint now", per watch address. */
    private static final Map<String, Runnable> REFUSAL_LISTENERS = new ConcurrentHashMap<>();
    private static boolean registered;

    private static String key(final String address) {
        return address.toUpperCase(Locale.ROOT);
    }

    static F91KeplerBondWatch watch(final String address) {
        return WATCHES.computeIfAbsent(key(address), a -> new F91KeplerBondWatch());
    }

    /** Called when a pairing failed with no link up, so the hint is checked at once. */
    static void setRefusalListener(final String address, final Runnable listener) {
        REFUSAL_LISTENERS.put(key(address), listener);
    }

    /** @return true when {@code listener} was the one set (and is now removed) */
    static boolean clearRefusalListener(final String address, final Runnable listener) {
        return REFUSAL_LISTENERS.remove(key(address), listener);
    }

    /** Registers the receiver once per process; later calls do nothing. */
    public static synchronized void ensureRegistered(@Nullable final Context context) {
        if (registered || context == null) {
            return;
        }
        ContextCompat.registerReceiver(context.getApplicationContext(), new F91KeplerBondReceiver(),
                new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED);
        registered = true;
    }

    @Override
    public void onReceive(final Context context, final Intent intent) {
        final BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (device == null || device.getAddress() == null) {
            return;
        }
        final int state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR);
        final int previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR);
        if (state == BluetoothDevice.BOND_NONE && previous == BluetoothDevice.BOND_BONDED
                && nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceStore.hasVoice(device.getAddress())) {
            nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceStore.forget(device.getAddress());
        }
        if (previous != BluetoothDevice.BOND_BONDING || state != BluetoothDevice.BOND_NONE) {
            return;
        }
        final String address = device.getAddress();
        if (!WATCHES.containsKey(key(address)) && !isKeplerName(device)) {
            return;
        }
        final int reason = intent.getIntExtra(F91KeplerBondWatch.EXTRA_UNBOND_REASON, -1);
        LOG.info("F91 pairing ended without a bond, reason {}", reason);
        final F91KeplerBondWatch watch = watch(address);
        if (!F91KeplerBondWatch.mayBeRefusal(reason)) {
            watch.onPairingAbandoned();
            return;
        }
        if (watch.onBondFailed()) {
            final Runnable listener = REFUSAL_LISTENERS.get(key(address));
            if (listener != null) {
                listener.run();
            }
        }
    }

    private static boolean isKeplerName(final BluetoothDevice device) {
        try {
            return F91KeplerCoordinator.isAdvertisedName(device.getName());
        } catch (final SecurityException e) {
            return false;
        }
    }
}
