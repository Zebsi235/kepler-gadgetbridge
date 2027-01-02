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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceStore;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.F91KeplerBondReceiver;
import nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.F91KeplerNotificationState;
import nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.F91KeplerSupport;

/**
 * Coordinator for the F91 Kepler watch — a custom Casio F-91W internal
 * replacement (CC2640R2F, firmware v3.1.0) that advertises as "F91 Kepler"
 * (later firmware may say "Kepler" or "Kepler Watch") and
 * exposes nine custom GATT services -- Notification, Image, Clock, Device
 * Control, Music, Find Phone, Alert, Weather and UI Config -- plus the standard
 * Battery and Device Information services. The sensitive characteristics
 * require an encrypted link; the watch uses legacy LE "Just Works" bonding
 * (no PIN).
 */
public class F91KeplerCoordinator extends AbstractBLEDeviceCoordinator {
    /** What the app calls a Kepler watch: new watches get it as their alias. */
    public static final String DISPLAY_NAME = "Kepler Watch";

    /** Today's firmware advertises "F91 Kepler"; "Kepler" and "Kepler Watch"
     *  are accepted too so a later rename of the advertised name does not
     *  lock the app out. */
    static final Pattern ADVERTISED_NAMES = Pattern.compile("F91 Kepler|Kepler|Kepler Watch");

    private final Map<String, F91KeplerNotificationState> notifications = new ConcurrentHashMap<>();

    public F91KeplerCoordinator() {
        // GB creates the coordinator while it scans, before the discovery screen
        // pairs: from then on a refused pairing is noticed (pairing-press hint).
        F91KeplerBondReceiver.ensureRegistered(GBApplication.getContext());
    }

    /** Whether a Bluetooth name is one the watch advertises. */
    public static boolean isAdvertisedName(@Nullable final String name) {
        return name != null && ADVERTISED_NAMES.matcher(name).matches();
    }

    @Override
    protected Pattern getSupportedDeviceName() {
        return ADVERTISED_NAMES;
    }

    /** A new watch is shown as "Kepler Watch", whatever name it advertises; renaming still works. */
    @Override
    public GBDevice createDevice(final GBDeviceCandidate candidate, final DeviceType deviceType) {
        final GBDevice device = super.createDevice(candidate, deviceType);
        device.setAlias(DISPLAY_NAME);
        return device;
    }

    /**
     * True for the names earlier app versions left on a watch: none (the
     * advertised "F91 Kepler" showed), the advertised name itself, or the
     * alias "Kepler" (kepler-2). A name the user typed is anything else.
     */
    public static boolean isOldDefaultName(final String alias) {
        return alias == null || alias.trim().isEmpty()
                || "F91 Kepler".equals(alias) || "Kepler".equals(alias);
    }

    @NonNull
    @Override
    public DeviceSupport createDeviceSupport(@NonNull final GBDevice device) {
        final String address = device.getAddress().toUpperCase(Locale.ROOT);
        return new F91KeplerSupport(notifications.computeIfAbsent(address, key -> new F91KeplerNotificationState()));
    }

    @Override
    protected void deleteDevice(@NonNull final GBDevice device, @NonNull final Device storedDevice,
                                @NonNull final DaoSession session) {
        notifications.remove(device.getAddress().toUpperCase(Locale.ROOT));
        VoiceStore.forget(device.getAddress());
    }

    @Override
    public String getManufacturer() {
        return "Kepler";
    }

    @Override
    public boolean reconnectsOnBluetoothOn(final GBDevice device) {
        return GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()).getBoolean(
                F91KeplerConstants.PREF_RECONNECT_ON_BT_ON, F91KeplerConstants.RECONNECT_ON_BT_ON_DEFAULT);
    }

    @Override
    public boolean prefersScanReconnect() {
        // After 2 h without a phone the watch advertises one 2-second burst per
        // minute. Direct retries back off to 64 s and Doze stretches them to
        // minutes, so they keep missing the burst; a filtered scan catches it.
        return true;
    }

    @Override
    public int getBondingStyle() {
        // Bond after discovery. F91 firmware v2.0.x requires an encrypted
        // (bonded) link for every clock/notification characteristic
        // (GATT_PERMIT_ENCRYPT_*), so an unbonded connection can't control the
        // watch. Pairing is legacy LE "Just Works" -- no PIN prompt (Secure
        // Connections doesn't fit the CC2640R2 RAM budget; see firmware #79).
        // Same approach the Casio BLE watch coordinators use. Was
        // BONDING_STYLE_NONE while the firmware chars were plaintext.
        return BONDING_STYLE_BOND;
    }

    @Override
    public DeviceKind getDeviceKind(@NonNull final GBDevice device) {
        return DeviceKind.WATCH;
    }

    @Override
    public boolean supportsFindDevice(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsAppNotifications(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsConnectionPriority() {
        // The support asks for low power itself after the connect setup (the
        // watch's battery on a phone link); the generic toggle would do nothing.
        return false;
    }

    @Override
    public boolean supportsPhoneCalls(@NonNull final GBDevice device) {
        // Incoming-call popup (onSetCallState); without it the call receiver is not registered.
        return true;
    }

    @Override
    public boolean supportsWeather(@NonNull final GBDevice device) {
        // Firmware Weather Service (E2F0): F91KeplerSupport.onSendWeather pushes
        // the current temperature (user's unit) + condition enum. Screen-os P4.
        return true;
    }

    @Override
    public int getAlarmSlotCount(final GBDevice device) {
        // Firmware 3.1: five recurring slots (Record ALARM, weekday repeat,
        // fixed 9-minute snooze on the watch). Older firmware holds a single
        // one-shot alarm (CHAR5 AlarmTime + CHAR6 AlarmEnabled), and so does a
        // watch whose version has not been read yet -- the slots appear once
        // the watch has reported 3.1 (F91KeplerFirmware#has31). See
        // F91KeplerSupport#onSetAlarms.
        return F91KeplerFirmware.has31(device.getFirmwareVersion())
                ? F91KeplerConstants.ALARM_SLOTS_31 : 1;
    }

    @Override
    public int[] getSupportedDeviceSpecificSettings(final GBDevice device) {
        // Offer only what this watch's firmware can act on. Each version-dependent
        // group lives in its own XML so it can be left out; a write to a
        // characteristic the firmware does not have is silently dropped by
        // TransactionBuilder, which showed the user a setting that never took.
        //
        // The 2.x groups are left out only when the version is known to be
        // older: they are the 3.0.3 baseline every shipped watch has, which is
        // what a watch whose version is not known yet is shown. The 3.1 groups
        // are always loaded but start HIDDEN: F91KeplerSettingsCustomizer shows
        // them only once the watch has reported 3.1, and reveals them live when
        // the version arrives while the screen is open. Loading them here is
        // what makes that live reveal possible. See F91KeplerFirmware.
        final String fw = device.getFirmwareVersion();
        // Seed the Watch modes lists BEFORE the screen inflates them: the list
        // preference persists its default over an absent value, which would
        // wipe an order set with the old per-mode dropdowns. Idempotent.
        F91KeplerModes.migrate(GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()));
        final List<Integer> xml = new ArrayList<>();
        xml.add(R.xml.devicesettings_timeformat);
        // Display and notification switches first (no category of their own), then
        // Clock face, Sounds, and what the phone does on the watch's timer/alarm.
        if (!F91KeplerFirmware.knownBelow(fw, F91KeplerFirmware.MIN_BRIGHTNESS)) {
            xml.add(R.xml.devicesettings_f91kepler_brightness);
        }
        xml.add(R.xml.devicesettings_f91kepler);
        // After devicesettings_f91kepler: its quiet switch depends on the popup
        // switch defined there. Hidden until the watch reports 3.1.
        xml.add(R.xml.devicesettings_f91kepler_31_face);
        // Hidden until the watch reports 3.2 (F91KeplerSettingsCustomizer.GATES).
        xml.add(R.xml.devicesettings_f91kepler_32_sound);
        if (!F91KeplerFirmware.knownBelow(fw, F91KeplerFirmware.MIN_ALERTS)) {
            xml.add(R.xml.devicesettings_f91kepler_alerts);
        }
        if (!F91KeplerFirmware.knownBelow(fw, F91KeplerFirmware.MIN_RADIO_SCHEDULE)) {
            xml.add(R.xml.devicesettings_f91kepler_sleep);
        }
        if (!F91KeplerFirmware.knownBelow(fw, F91KeplerFirmware.MIN_MODE_ORDER_10)) {
            xml.add(R.xml.devicesettings_f91kepler_modes);
        }
        // Hidden until the watch reports 3.1, like the face options above.
        xml.add(R.xml.devicesettings_f91kepler_31_screens);
        if (!F91KeplerFirmware.knownBelow(fw, F91KeplerFirmware.MIN_IMAGE)) {
            xml.add(R.xml.devicesettings_f91kepler_image);
            xml.add(R.xml.devicesettings_f91kepler_live);
        }
        xml.add(R.xml.devicesettings_f91kepler_control);
        final int[] out = new int[xml.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = xml.get(i);
        }
        return out;
    }

    @Override
    public DeviceSpecificSettingsCustomizer getDeviceSpecificSettingsCustomizer(
            @NonNull final GBDevice device) {
        // Opens the image screen, forwards watch-side changes (SEND_KEYS) and
        // shows each newer group only on a watch known to have it (GATES).
        return new F91KeplerSettingsCustomizer();
    }

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_f91_kepler;
    }

    @Override
    public int getDefaultIconResource() {
        return R.drawable.ic_device_kepler;
    }
}
