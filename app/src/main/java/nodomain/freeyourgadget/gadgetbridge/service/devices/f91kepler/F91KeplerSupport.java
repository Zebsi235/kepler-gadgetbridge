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

import nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceLink;
import nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceStream;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventFindPhone;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventNotificationControl;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerFirmware;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerImageCodec;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerImageStore;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerLaps;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerLivePicture;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerModes;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerTransfer;
import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerZone;
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec;
import nodomain.freeyourgadget.gadgetbridge.model.weather.Weather;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattService;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.IntentListener;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.battery.BatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.battery.BatteryInfoProfile;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfo;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfoProfile;

/**
 * Talks the F91 Kepler's native GATT services (see {@link F91KeplerConstants}).
 * Maps Gadgetbridge's callbacks onto the watch's capabilities:
 * <ul>
 *   <li>{@link #onSetTime()} → Time + TimeZone characteristics</li>
 *   <li>{@link #onNotification} / {@link #onDeleteNotification} → bar bitmask
 *       (+ optional sender popup)</li>
 *   <li>{@link #onSetCallState} → incoming-call popup</li>
 *   <li>battery → standard Battery Service (read + notify)</li>
 *   <li>{@link #onFindDevice} → flash the "FIND" alert on the watch,
 *       {@link #onReboot} / {@link #onFactoryReset} → reboot / clear bonds</li>
 *   <li>{@link #onSendConfiguration} → 12/24h time mode, DST flag, mode order,
 *       display brightness, sleep window, image upload, and on firmware 3.1 the
 *       UiOptions switches and counter names</li>
 *   <li>firmware 3.1: {@link #onSetAlarms} → five Record ALARM slots;
 *       {@link #onSendWeather} → also the 7-day forecast and sunrise/sunset</li>
 * </ul>
 */
public class F91KeplerSupport extends AbstractBTLESingleDeviceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(F91KeplerSupport.class);

    /** Rested battery voltage from this link's last Diagnostics read, -1 = none. */
    private volatile float batteryVoltage = -1f;
    /** {@link #batteryVoltage} was just read and is not stored as a sample yet. */
    private volatile boolean batteryVoltageFresh;
    private final GBDeviceEventVersionInfo versionCmd = new GBDeviceEventVersionInfo();
    private final BatteryInfoProfile<F91KeplerSupport> batteryInfoProfile;
    private final DeviceInfoProfile<F91KeplerSupport> deviceInfoProfile;
    private final F91KeplerNotificationTracker notificationTracker = new F91KeplerNotificationTracker();
    // Ids that came from NotificationListener, the only source
    // whose removals can be checked again after a disconnect (an SMS from
    // SMSReceiver is never removed by anything, so it must not be dropped as
    // "gone from the phone"). Mapped to the notification's key ("" if none),
    // which still finds it on the phone after the listener restarted.
    private final Map<Integer, String> listenerNotificationIds = new ConcurrentHashMap<>();

    /** Recent notifications for the watch's Notifications mode, newest first,
     *  capped at the firmware's ring size. GB owns the active set; the watch is
     *  told the current top-N (so dismissals are reflected). */
    private static final int F91_RECENT_MAX = 5;

    /** Upload attempts per reconciliation round: the first try plus one retry. */
    private static final int IMAGE_MAX_ATTEMPTS = 2;
    /** Uploads spent on the current frame; reset once the watch confirms it.
     *  Touched from both the service thread and the GATT callback thread. */
    private volatile int imageAttempts;
    /** The connect check's read is on its way: its answer uploads the stored
     *  frame if needed, so a Send meanwhile must not start a second upload. */
    private volatile boolean imageCheckPending;
    /** Progress, done and failed for every transfer to the watch. */
    private final F91KeplerTransfers transfers = new F91KeplerTransfers(this);

    /**
     * Firmware 3.1 alarm read-back: the five slots as the watch holds them,
     * filled by {@link #onCharacteristicRead}. {@code alarmSetGen} counts the
     * phone's own alarm writes, so a read that raced a user edit is discarded
     * instead of overruling it.
     */
    private final int[][] alarmReadSlots = new int[F91KeplerConstants.ALARM_SLOTS_31][];
    private volatile int alarmSetGen;
    private volatile int alarmReadGen = -1;
    private volatile boolean alarmReadWrite;
    /**
     * When the last alarm alert started (elapsedRealtime) and its local minute
     * (h*60+m), for {@link #switchOffRingingOneShots}. {@code alarmRangHmLate}:
     * the minute a few seconds later, for a watch clock running ahead of the phone.
     */
    private volatile long alarmRangAt;
    private volatile int alarmRangHm = -1;
    private volatile int alarmRangHmLate = -1;
    /** The slots the watch held a one-shot in for one of these minutes when the alert came. */
    private volatile Set<Integer> alarmRangSlots = java.util.Collections.emptySet();
    /** The running read-back was started by an alarm alert (not by the connect). */
    private volatile boolean alarmReadAfterRing;
    /**
     * Firmware 3.2 SOUND_CFG as last read from this watch (6 or 8 bytes, no
     * CRC), null until read. The sound switches are written as a change of
     * these bytes, so what the companion app or the watch set stays.
     */
    private volatile byte[] soundCfg;
    /** SOUND_CFG select + reads queued and not answered yet (guarded by soundWriteKeys). */
    private int soundReadsPending;
    /** A SOUND_CFG select + read is on the air right now: set when its transaction starts. */
    private volatile boolean soundInFlight;
    /** The five ALARM_SOUND reads (snooze length) are on the air; their payloads so far. */
    private volatile boolean alarmSoundInFlight;
    private final byte[][] alarmSounds = new byte[F91KeplerConstants.ALARM_SLOTS_31][];
    private int alarmSoundsGot;
    /** The hourly chime's EVENT_TONE read (firmware 3.3.0) is on the air, behind the alarm sounds. */
    private volatile boolean chimeToneInFlight;
    /** The connect read adopts the watch's values into the switches; later reads only refresh. */
    private volatile boolean soundAdopt;
    /** The switches to write once the fresh SOUND_CFG arrives (empty: just adopt the watch's). */
    private final java.util.Set<String> soundWriteKeys = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());

    /** Firmware version read over DIS on THIS connection (null until then).
     *  Every 3.1 write is gated on it, not on the cached device version: a
     *  watch reflashed to older firmware since the last connect must never be
     *  sent a characteristic it no longer has. */
    private volatile String connectedFw;
    /** The firmware revision was read on THIS connection. The device information
     *  profile keeps the last connection's values, so reports before this read
     *  can carry the old version (a watch reflashed while away). */
    private volatile boolean fwRevisionRead;

    /** A 4-byte TimeZone write is waiting for its answer (fallback below). */
    private volatile boolean tzWideInFlight;
    /** This watch refused the 4-byte TimeZone write: send 2 bytes for the rest of the link. */
    private volatile boolean tzWideRefused;

    /** Newest first. Changed on the main thread (onNotification) and read on the
     *  GATT thread (initializeDevice): every access holds its lock. */
    private final List<RecentNotif> recent = new ArrayList<>();
    private static final class RecentNotif {
        final int id;
        final String app;
        final String sender;
        /** 1-255: what the watch echoes when this entry is dismissed on it. */
        final int token;
        RecentNotif(final int id, final String app, final String sender, final int token) {
            this.id = id; this.app = app; this.sender = sender; this.token = token;
        }
    }
    /** Last dismiss token handed out; guarded by {@link #recent}. */
    private int lastToken;

    public F91KeplerSupport() {
        super(LOG);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_NOTIFICATION);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_CLOCK);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_DEVICE_CONTROL);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_WEATHER);
        addSupportedService(VoiceStream.SERVICE);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_MUSIC);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_FIND_PHONE);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_ALERT);   // issue #209
        addSupportedService(F91KeplerConstants.UUID_SERVICE_UI_CONFIG);
        addSupportedService(F91KeplerConstants.UUID_SERVICE_IMAGE);
        addSupportedService(GattService.SERVICE_BATTERY.uuid);
        addSupportedService(GattService.SERVICE_DEVICE_INFORMATION.uuid);

        final IntentListener batteryListener = intent -> {
            if (BatteryInfoProfile.ACTION_BATTERY_INFO.equals(intent.getAction())) {
                handleBatteryInfo(intent.getParcelableExtra(BatteryInfoProfile.EXTRA_BATTERY_INFO));
            }
        };
        batteryInfoProfile = new BatteryInfoProfile<>(this);
        batteryInfoProfile.addListener(batteryListener);
        addSupportedProfile(batteryInfoProfile);

        final IntentListener deviceInfoListener = intent -> {
            if (DeviceInfoProfile.ACTION_DEVICE_INFO.equals(intent.getAction())) {
                handleDeviceInfo(intent.getParcelableExtra(DeviceInfoProfile.EXTRA_DEVICE_INFO));
            }
        };
        deviceInfoProfile = new DeviceInfoProfile<>(this);
        deviceInfoProfile.addListener(deviceInfoListener);
        addSupportedProfile(deviceInfoProfile);
    }

    @Override
    public boolean useAutoConnect() {
        return false;
    }

    @Override
    protected TransactionBuilder initializeDevice(final TransactionBuilder builder) {
        // A new connection: forget the previous one's firmware version, so the
        // 3.1 gate (has31) is closed until THIS watch has reported its version.
        closeVoice();
        connectedFw = null;
        synchronized (this) {
            linkInitialized = false;
            restoresPendingFw = null;
        }
        fwRevisionRead = false;
        // This link's voltage comes with its first Diagnostics read.
        batteryVoltage = -1f;
        tzWideInFlight = false;
        tzWideRefused = false;
        soundCfg = null;
        synchronized (soundWriteKeys) {
            soundReadsPending = 0;
            // Changes still waiting (a deferred read, a dropped link): the next connect writes them.
            addSoundDirty(GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()), soundWriteKeys);
            soundWriteKeys.clear();
        }
        soundInFlight = false;
        // A snooze change still to send keeps its dirty flag (set on the change, cleared
        // only after all five writes); a read that only showed the watch's value marks nothing.
        alarmSoundInFlight = false;
        chimeToneInFlight = false;
        soundAdopt = false;
        builder.setDeviceState(GBDevice.State.INITIALIZING);
        renameOldDefault();
        // DIS first: it is readable without encryption, so a watch that refuses
        // to pair (3.3.7, no press) still tells a phone it never set up which
        // firmware it runs, and the press hint can be shown. The writes below
        // are built now, so reading the version earlier does not change them.
        deviceInfoProfile.requestDeviceInfo(builder);
        if (GBApplication.getPrefs().syncTime()) {
            transfers.add(builder, F91KeplerTransfer.TIME, false, this::addSetTime);
        }
        // The sleep window is re-pushed on every connect (issue #213): a
        // reflashed watch or a wiped SNV would otherwise spend the night
        // reachable when it was asked to be quiet, and the user would have to
        // notice and toggle the setting to fix it.
        transfers.add(builder, F91KeplerTransfer.SETTINGS, false, b -> {
            addTimeMode(b);
            addDst(b);
            addRadioSchedule(b);
        });
        builder.setDeviceState(GBDevice.State.INITIALIZED);
        // The encrypted writes above went through: the bond is good.
        builder.run(this::onLinkInitialized);
        batteryInfoProfile.requestBatteryInfo(builder);
        batteryInfoProfile.enableNotify(builder, true);
        // Subscribe to the Music Control PlaybackCmd notify (P6): the watch is a
        // media remote, so each button press arrives as a notification.
        builder.notify(F91KeplerConstants.UUID_CHAR_MUSIC_CMD, true);
        // Subscribe to the Find Phone notify: a button on the watch's Find Phone
        // mode rings/stops this phone.
        builder.notify(F91KeplerConstants.UUID_CHAR_FIND_PHONE_CMD, true);
        // The watch pushes an AlertEvent when its timer expires or its alarm
        // fires, so this phone can ring/vibrate as a backup (issue #209).
        builder.notify(F91KeplerConstants.UUID_CHAR_ALERT_EVENT, true);
        // Re-push the cached weather on connect: the watch's weather is volatile
        // (RAM only, wiped on reset/reconnect), and GB otherwise only sends on a
        // weather refresh -- so without this a reconnect leaves the slot empty
        // until the next refresh. No-op if GB has no weather yet.
        transfers.add(builder, F91KeplerTransfer.WEATHER, false, this::addWeather);
        // Likewise re-push the notification history (also volatile on the watch),
        // and the face's notification mark with it: a notification dismissed on
        // the phone while the link was down would otherwise leave the mark lit.
        // GB drops removals for a device that is not connected, so first forget
        // the notifications the phone no longer shows.
        dropInactiveNotifications();
        transfers.add(builder, F91KeplerTransfer.NOTIFICATIONS, false, this::addNotificationState);
        // And the uploaded image -- but that one is 28 writes, so ask the watch
        // what it is holding first instead of re-sending it on every reconnect.
        // A live picture switched off while the watch was away is not sent again.
        dropLiveFrameIfOff();
        addImageCheck(builder);
        // Link parameters last, in their own transaction so a refusal costs nothing else.
        builder.run(this::queueLinkParameters);
        return builder;
    }

    /**
     * After the connect setup: a larger MTU, so the watch's longer reads and
     * notifies are not cut (the watch answers with what it can take), and the
     * low-power connection priority, so an idle link does not keep the watch's
     * radio busy (Android's default interval drew about 20 times the current of
     * the watch's own). The watch then asks for its preferred interval itself.
     */
    private void queueLinkParameters() {
        final TransactionBuilder b = createTransactionBuilder("link parameters");
        // A history entry dismissed on the watch (firmware 3.3.4); here, so a
        // failed subscription cannot cut the connect setup short.
        if (hasDismissNotify()) {
            b.notify(F91KeplerConstants.UUID_CHAR_NOTIFICATION_DISMISS, true);
        }
        b.requestMtu(F91KeplerConstants.MTU_REQUEST);
        b.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER);
        if (F91KeplerFirmware.atLeast(connectedFw,F91KeplerFirmware.MIN_VOICE)
                && getCharacteristic(VoiceStream.CAPS) != null && getCharacteristic(VoiceStream.OWNER) != null
                && getCharacteristic(VoiceStream.COMMAND) != null && getCharacteristic(VoiceStream.EVENT) != null
                && getCharacteristic(VoiceStream.AUDIO) != null) {
            b.read(VoiceStream.CAPS);
        }
        b.queue();
    }

    /**
     * Watches added by earlier app versions show as "F91 Kepler" (no alias) or
     * "Kepler". Rename them once to "Kepler Watch"; a name the user typed stays,
     * and so does any name set after this ran (the flag stops a second pass).
     */
    private void renameOldDefault() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (prefs.getBoolean(F91KeplerConstants.PREF_NAME_MIGRATED, false)) {
            return;
        }
        if (F91KeplerCoordinator.isOldDefaultName(getDevice().getAlias())) {
            getDevice().setAlias(F91KeplerCoordinator.DISPLAY_NAME);
            // DBHelper.getDevice writes a changed alias back to the device row.
            try (DBHandler db = GBApplication.acquireDB()) {
                DBHelper.getDevice(getDevice(), db.getDaoSession());
            } catch (final Exception e) {
                LOG.warn("F91 could not store the new watch name, trying again next connect", e);
                return;
            }
            getDevice().sendDeviceUpdateIntent(getContext());
        }
        prefs.edit().putBoolean(F91KeplerConstants.PREF_NAME_MIGRATED, true).apply();
    }

    /**
     * The watch's Music screen pushes a playback command over the Music Control
     * notify (D2F1). Translate it into a media-control event for the active media
     * player. Other notifications fall through to the base handler.
     */
    @Override
    public boolean onCharacteristicChanged(final BluetoothGatt gatt,
                                           final BluetoothGattCharacteristic characteristic,
                                           final byte[] value) {
        final VoiceLink link = voice;
        if (VoiceStream.EVENT.equals(characteristic.getUuid()) || VoiceStream.AUDIO.equals(characteristic.getUuid())) {
            if (link != null) link.packet(characteristic.getUuid(),value);
            return true;
        }
        if (F91KeplerConstants.UUID_CHAR_MUSIC_CMD.equals(characteristic.getUuid())
                && value != null && value.length >= 1) {
            final GBDeviceEventMusicControl.Event event = F91KeplerProtocol.musicCommand(value[0]);
            if (event != GBDeviceEventMusicControl.Event.UNKNOWN) {
                handleGBDeviceEvent(new GBDeviceEventMusicControl(event));
                return true;
            }
        }
        if (F91KeplerConstants.UUID_CHAR_FIND_PHONE_CMD.equals(characteristic.getUuid())
                && value != null && value.length >= 1) {
            final GBDeviceEventFindPhone.Event event = F91KeplerProtocol.findPhoneCommand(value[0]);
            if (event != GBDeviceEventFindPhone.Event.UNKNOWN) {
                // The user's own find-phone now owns the ring: no alert stop or
                // timeout may end it until the user does (or it expires).
                final long userSince = event != GBDeviceEventFindPhone.Event.STOP
                        ? SystemClock.elapsedRealtime() : 0;
                alertHandler.post(() -> {
                    userFindPhoneSince = userSince;
                    alertRinging = false;
                    alertHandler.removeCallbacks(alertRingTimeout);
                });
                final GBDeviceEventFindPhone fp = new GBDeviceEventFindPhone();
                fp.event = event;
                handleGBDeviceEvent(fp);
                return true;
            }
        }
        if (F91KeplerConstants.UUID_CHAR_ALERT_EVENT.equals(characteristic.getUuid())
                && value != null && value.length >= 1) {
            if (link != null) link.interrupt();
            handleAlertEvent(value[0]);
            return true;
        }
        if (F91KeplerConstants.UUID_CHAR_NOTIFICATION_DISMISS.equals(characteristic.getUuid())) {
            handleWatchDismiss(value);
            return true;
        }
        return super.onCharacteristicChanged(gatt, characteristic, value);
    }

    /**
     * Raise a phone-side alert for a watch timer/alarm event (issue #209).
     *
     * <p>Gated per event type, because the two are wanted independently: a timer
     * is usually deliberate and nearby, an alarm often is not. If the relevant
     * switch is off the event is swallowed silently -- the watch has no way to
     * know the phone's preference and should not need one.
     */
    private void handleAlertEvent(final byte ev) {
        if (ev == F91KeplerConstants.ALERT_EVENT_STOPPED) {
            // Not gated by the switches (one turned off mid-ring must not leave
            // the phone ringing); stopAlertRing decides if the ring is the alert's.
            alertHandler.post(() -> stopAlertRing("the watch alert ended"));
            return;
        }
        if (ev == F91KeplerConstants.ALERT_EVENT_ALARM && has31()) {
            final Calendar now = Calendar.getInstance();
            alarmRangAt = 0L;          // the minutes below are never read with a fresh time
            alarmRangHm = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
            now.add(Calendar.SECOND, RANG_SKEW_S);
            alarmRangHmLate = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
            final F91KeplerAlarmsOnWatch onWatch = alarmsOnWatch();
            final Set<Integer> rangSlots = new HashSet<>();
            for (int i = 0; i < F91KeplerConstants.ALARM_SLOTS_31; i++) {
                if (onWatch.holdsOneShotAt(i, alarmRangHm) || onWatch.holdsOneShotAt(i, alarmRangHmLate)) {
                    rangSlots.add(i);
                }
            }
            alarmRangSlots = rangSlots;
            alarmRangAt = SystemClock.elapsedRealtime();
            readAlarmSlots(false, true);     // a one-shot just switched itself off
        }
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final boolean enabled;
        if (ev == F91KeplerConstants.ALERT_EVENT_ALARM) {
            enabled = prefs.getBoolean(F91KeplerConstants.PREF_ALERT_ALARM, true);
        } else if (ev == F91KeplerConstants.ALERT_EVENT_TIMER) {
            enabled = prefs.getBoolean(F91KeplerConstants.PREF_ALERT_TIMER, true);
        } else {
            enabled = false;    // unknown event: never guess
        }
        if (!enabled) {
            return;
        }
        final boolean vibrateOnly = "vibrate".equals(
                prefs.getString(F91KeplerConstants.PREF_ALERT_MODE, "ring"));
        final GBDeviceEventFindPhone.Event event =
                F91KeplerProtocol.alertEvent(ev, vibrateOnly);
        if (event != GBDeviceEventFindPhone.Event.UNKNOWN) {
            // Marked here, not in the posted part, so a dispose() that drops the
            // pending post still knows this ring is running.
            alertRinging = true;
            alertGen++;
            sendFindPhone(event);
            startAlertRingTimeout();
        }
    }

    private volatile VoiceLink voice;
    private volatile long voiceRing;

    private void closeVoice() {
        VoiceLink link = voice;
        voice = null;
        if (link != null) link.close();
        if (voiceRing != 0 && voiceRing == userFindPhoneSince) {
            userFindPhoneSince = 0;
            sendFindPhone(GBDeviceEventFindPhone.Event.STOP);
        }
        voiceRing = 0;
    }

    private void voiceControl(String action) {
        if ("RING".equals(action) || "STOP".equals(action)) {
            boolean ring = "RING".equals(action);
            long start = ring ? SystemClock.elapsedRealtime() : 0;
            userFindPhoneSince = voiceRing = start;
            alertRinging = false;
            alertHandler.removeCallbacks(alertRingTimeout);
            sendFindPhone(ring ? GBDeviceEventFindPhone.Event.START : GBDeviceEventFindPhone.Event.STOP);
            if (ring) alertHandler.postDelayed(() -> {
                if (userFindPhoneSince == start && voiceRing == start) voiceControl("STOP");
            },30000);
        } else {
            handleGBDeviceEvent(new GBDeviceEventMusicControl(GBDeviceEventMusicControl.Event.valueOf(action)));
        }
    }

    private void sendFindPhone(final GBDeviceEventFindPhone.Event event) {
        final GBDeviceEventFindPhone fp = new GBDeviceEventFindPhone();
        fp.event = event;
        handleGBDeviceEvent(fp);
    }

    /** All alert-ring state changes run on this one thread, so a stop from the
     *  watch and the timeout cannot race. */
    private final Handler alertHandler = new Handler(Looper.getMainLooper());
    /** True while the phone ring is the one the last alert started. */
    private volatile boolean alertRinging;
    /** Counts the alerts that started a ring, so a late close cannot end a newer one. */
    private volatile int alertGen;
    /** alertGen when the find-phone screen last closed. */
    private int closedGen;
    /**
     * elapsedRealtime when the user started a find-phone from the watch, 0 when
     * none. It expires (F91KeplerProtocol.USER_FIND_PHONE_MAX_MS) because the
     * clearing calls can be lost: a Found tapped while the link is down, or
     * Android showing only a notification and never the find-phone screen.
     */
    private volatile long userFindPhoneSince;
    private final Runnable alertRingTimeout =
            () -> stopAlertRing("no stop from the watch within its ring time");

    /** Stops the phone ring an alert started, unless the user's find-phone owns it. */
    private void stopAlertRing(final String why) {
        alertHandler.removeCallbacks(alertRingTimeout);
        final boolean stop = F91KeplerProtocol.shouldStopAlertRing(
                alertRinging, userFindPhoneSince, SystemClock.elapsedRealtime());
        alertRinging = false;
        if (stop) {
            LOG.info("F91 alert ring stopped on the phone: {}", why);
            sendFindPhone(GBDeviceEventFindPhone.Event.STOP);
        }
    }

    /** Firmware before 3.3.2 never says the alert ended; stop when the watch's does. */
    private void startAlertRingTimeout() {
        alertHandler.post(() -> {
            alertHandler.removeCallbacks(alertRingTimeout);
            alertHandler.postDelayed(alertRingTimeout, F91KeplerConstants.ALERT_RING_TIMEOUT_MS);
        });
    }

    /**
     * FindPhoneActivity calls this with false when it closes (Found tapped or a
     * STOP). Found on a ring a watch alert started also stops the alert on the
     * watch (firmware 3.3.2); a ring the watch already ended writes nothing.
     */
    @Override
    public void onFindPhone(final boolean start) {
        if (start) {
            // The screen came back (turning the phone recreates it): it still rings
            alertHandler.post(() -> alertHandler.removeCallbacks(phoneRingClosed));
        } else {
            final int gen = alertGen;
            alertHandler.post(() -> {
                closedGen = gen;
                alertHandler.removeCallbacks(phoneRingClosed);
                alertHandler.postDelayed(phoneRingClosed, PHONE_RING_CLOSED_GRACE_MS);
            });
        }
    }

    /**
     * The find-phone screen calls onFindPhone(false) whenever it is destroyed,
     * also when turning the phone recreates it; the new one calls
     * onFindPhone(true) at once. Only a close that stays closed this long ends
     * the ring here (and on the watch).
     */
    private static final long PHONE_RING_CLOSED_GRACE_MS = 1_500;
    private final Runnable phoneRingClosed = () -> {
        userFindPhoneSince = 0;
        if (alertGen != closedGen) {
            // Another alert started its ring since the screen closed: that one stays
            LOG.info("F91 find-phone screen closed before a new alert: the new ring stays");
            return;
        }
        final boolean stopWatch = F91KeplerProtocol.stopWatchAlertToo(alertRinging, connectedFw);
        alertRinging = false;
        alertHandler.removeCallbacks(alertRingTimeout);
        if (!stopWatch) {
            return;
        }
        if (getDevice().isInitialized()) {
            LOG.info("F91 alert stopped on the phone: stopping it on the watch too");
            final TransactionBuilder builder = createTransactionBuilder("stop watch alert");
            builder.write(F91KeplerConstants.UUID_CHAR_ALERT_EVENT, F91KeplerProtocol.alertStop());
            builder.queue();
        } else {
            LOG.info("F91 alert stopped on the phone while the watch is away: it rings out on its own");
        }
    };

    private F91KeplerBondWatch bondWatch() {
        return F91KeplerBondReceiver.watch(getDevice().getAddress());
    }

    /** Delay between checks on a link stuck after a security failure. */
    private static final long STUCK_CHECK_MS = 5_000;
    /** Checks (2 min) before the link is dropped even while Android still says pairing. */
    private static final int STUCK_CHECKS_MAX = 24;
    /**
     * Longest wait before dropping a link without a bond. Each such drop
     * reconnects and Android asks to pair again, so the wait doubles up to this
     * to keep an unanswered pairing dialog from popping up every few seconds.
     */
    private static final long STUCK_UNBONDED_MAX_MS = 5 * 60_000;
    private final Handler stuckHandler = new Handler(Looper.getMainLooper());
    /** Links dropped without a bond since the last initialisation. */
    private int unbondedDrops;

    /** See {@link F91KeplerBondWatch#stuckLink}. */
    private void watchStuckLink(final BluetoothGatt gatt) {
        stuckHandler.removeCallbacksAndMessages(null);
        final long firstDelay = Math.min(STUCK_CHECK_MS << Math.min(unbondedDrops, 6), STUCK_UNBONDED_MAX_MS);
        stuckHandler.postDelayed(new Runnable() {
            private int checks;

            @Override
            public void run() {
                try {
                    check();
                } catch (final SecurityException e) {
                    // Bluetooth permission taken away while connected: this runs on
                    // the main thread, where it would crash the app.
                    LOG.warn("F91 stuck-link check stopped: no Bluetooth permission, the link is left as it is", e);
                }
            }

            private void check() {
                final int bondState = gatt.getDevice().getBondState();
                checks++;
                final boolean bonding = bondState == BluetoothDevice.BOND_BONDING && checks < STUCK_CHECKS_MAX;
                switch (bondWatch().stuckLink(bonding)) {
                    case WAIT:
                        stuckHandler.postDelayed(this, STUCK_CHECK_MS);
                        break;
                    case DROP:
                        if (bondState != BluetoothDevice.BOND_BONDED) {
                            unbondedDrops++;
                        }
                        LOG.warn("F91 link failed the security step and did not end: disconnecting so it reconnects");
                        gatt.disconnect();
                        break;
                    default:
                        break;
                }
            }
        }, firstDelay);
    }

    @Override
    public void dispose() {
        closeVoice();
        liveDisposed = true;   // first: a late link-up must not set the refusal listener again
        forgetLaps();   // a local disconnect need not report the link down
        clearRefusalListener();
        pressHintHandler.removeCallbacksAndMessages(null);
        batteryPoll.close();
        stuckHandler.removeCallbacksAndMessages(null);
        liveHandler.removeCallbacksAndMessages(null);
        liveExecutor.shutdownNow();
        notificationExpiryHandler.removeCallbacksAndMessages(null);
        legacyAlarmHandler.removeCallbacksAndMessages(null);
        transfers.dispose();
        // The phone ring has no timer of its own: once disposed nothing else
        // would stop an alert ring, so stop it now.
        alertHandler.removeCallbacksAndMessages(null);
        stopAlertRing("the watch support was closed");
        super.dispose();
    }

    /**
     * Battery, voltage and counters while connected: the watch reports its
     * battery level only on connect and on a change, so the battery chart
     * would stay nearly empty. Each poll stores one sample (with the voltage).
     */
    private final F91KeplerPollTimer batteryPoll = new F91KeplerPollTimer(GBApplication.getContext(),
            F91KeplerConstants.BATTERY_POLL_MS, () -> {
                if (getDevice().isInitialized()) {
                    queueBatteryPoll();
                }
            });
    /**
     * Counter answers still expected from the reads on the air. Every other record
     * read clears it when it starts: Android may have refused a counter read locally,
     * and then nothing called back.
     */
    private volatile int counterReadsLeft;
    /** As counterReadsLeft, for the stopwatch lap reads; the reader collects their answers. */
    private volatile int lapReadsLeft;
    private volatile F91KeplerLaps.Reader lapReader;
    /** A lap read succeeded on this link: the poll stops reading them (they change only when the wearer takes one). */
    private volatile boolean lapsReadOnLink;

    /**
     * A new record read starts (transactions run one at a time): a counter or lap read
     * still "on the air" was dropped without a callback, so it is not waited for any more.
     */
    private void endPendingReads() {
        counterReadsLeft = 0;
        lapReadsLeft = 0;
        lapReader = null;
    }

    private void queueBatteryPoll() {
        // Diagnostics first, so the battery event below carries this voltage. Its own
        // transaction: a failed read aborts the rest of a transaction, and the battery
        // sample and the counters must not depend on it.
        final TransactionBuilder diag = createTransactionBuilder("battery voltage");
        // A read Android refuses locally has no callback: start without a voltage.
        diag.run(() -> batteryVoltage = -1f);
        diag.read(F91KeplerConstants.UUID_CHAR_DIAGNOSTICS);
        diag.queue();
        final TransactionBuilder builder = createTransactionBuilder("battery and counters");
        batteryInfoProfile.requestBatteryInfo(builder);
        addCounterReads(builder);
        builder.queue();
        if (!lapsReadOnLink && F91KeplerFirmware.has31(connectedFw)) {
            // Its own transaction, like the voltage: a failed counter read must not stop it.
            // Until one read succeeds, every poll tries again.
            queueLapReads();
        }
    }

    /** The stopwatch can be reset while away: "Not read yet" until the next read (as on iOS). */
    private void forgetLaps() {
        if (getDevice() == null) {
            return;
        }
        synchronized (lapsPrefLock) {
            GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                    .remove(F91KeplerConstants.PREF_STOPWATCH_LAPS)
                    .apply();
        }
    }

        private void addCounterReads(final TransactionBuilder builder) {
        if (!F91KeplerFirmware.has31(connectedFw)) {
            return;
        }
        builder.run(() -> {
            endPendingReads();
            counterReadsLeft = F91KeplerConstants.COUNTERS;
        });
        for (int i = 0; i < F91KeplerConstants.COUNTERS; i++) {
            builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                          F91KeplerProtocol.record(F91KeplerConstants.REC_COUNTER, i, new byte[0]));
            builder.read(F91KeplerConstants.UUID_CHAR_RECORD);
        }
    }

    private void onCounterRead(@Nullable final byte[] value) {
        counterReadsLeft--;
        final int[] counter = F91KeplerProtocol.counterValue(value);
        if (counter != null) {
            GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                    .putInt(F91KeplerConstants.PREF_COUNTER_VALUE_PREFIX + counter[0], counter[1])
                    .apply();
        }
        if (counterReadsLeft <= 0) {
            counterReadsLeft = 0;
            // The settings screen refreshes the counter summaries on a device update.
            getDevice().sendDeviceUpdateIntent(getContext());
        }
    }

    private void queueLapReads() {
        if (!F91KeplerFirmware.has31(connectedFw)) {
            return;
        }
        final TransactionBuilder builder = createTransactionBuilder("read stopwatch laps");
        builder.run(() -> {
            endPendingReads();
            lapReader = new F91KeplerLaps.Reader();
            lapReadsLeft = F91KeplerLaps.SLOTS;
        });
        for (int i = 0; i < F91KeplerLaps.SLOTS; i++) {
            builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                          F91KeplerProtocol.record(F91KeplerConstants.REC_LAP, i, new byte[0]));
            builder.read(F91KeplerConstants.UUID_CHAR_RECORD);
        }
        builder.queue();
    }

    private void onLapRead(@Nullable final byte[] value) {
        final F91KeplerLaps.Reader reader = lapReader;
        if (reader == null) {
            return;
        }
        reader.accept(value);
        if (--lapReadsLeft > 0) {
            return;
        }
        final List<F91KeplerLaps.Lap> laps = reader.result();
        endPendingReads();
        if (laps == null) {
            LOG.warn("F91 stopwatch laps unreadable, keeping the last list");
            return;
        }
        synchronized (lapsPrefLock) {
            if (liveDisposed) {
                return;   // dispose() forgot the list; a read finishing after it must not bring it back
            }
            lapsReadOnLink = true;
            GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                    .putString(F91KeplerConstants.PREF_STOPWATCH_LAPS, F91KeplerLaps.store(laps))
                    .apply();
        }
        // The settings screen refreshes the list on a device update.
        getDevice().sendDeviceUpdateIntent(getContext());
    }

    private void onDiagnosticsRead(@Nullable final byte[] value) {
        final int mv = F91KeplerProtocol.restedMillivolts(value);
        // No value (failed read, older firmware, not measured): no voltage rather
        // than storing the last one again.
        batteryVoltage = mv > 0 ? mv / 1000f : -1f;
        batteryVoltageFresh = mv > 0;
    }

    @Override
    public void onReadConfiguration(final String config) {
        if (F91KeplerConstants.READ_COUNTERS.equals(config)) {
            if (getDevice().isInitialized()) {
                final TransactionBuilder builder = createTransactionBuilder("read counters");
                addCounterReads(builder);
                builder.queue();
            }
            return;
        }
        if (F91KeplerConstants.READ_LAPS.equals(config)) {
            if (getDevice().isInitialized()) {
                queueLapReads();
            }
            return;
        }
        super.onReadConfiguration(config);
    }

    private void onLinkInitialized() {
        batteryPoll.start(F91KeplerConstants.BATTERY_POLL_FIRST_MS);
        unbondedDrops = 0;
        bondWatch().onInitialized();
        F91KeplerPairAgainReceiver.cancelNotification(getContext(), getDevice().getAddress());
        runPendingRestores();
        // The live picture after the connect setup and its image check have settled.
        liveHandler.removeCallbacks(liveTick);
        liveHandler.postDelayed(liveTick, F91KeplerConstants.LIVE_CONNECT_DELAY_MS);
    }

    @Override
    public void onConnectionStateChange(final BluetoothGatt gatt, final int status, final int newState) {
        super.onConnectionStateChange(gatt, status, newState);
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            onBondLinkUp();
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            closeVoice();
            batteryPoll.stop();
            endPendingReads();
            lapsReadOnLink = false;
            forgetLaps();
            stuckHandler.removeCallbacksAndMessages(null);
            liveHandler.removeCallbacks(liveTick);
            // The queue is dropped without write callbacks, so nothing else would
            // end a transfer that was on the air.
            transfers.onLinkLost();
            imageCheckPending = false;
            boolean bonded;
            try {
                bonded = gatt.getDevice().getBondState() == BluetoothDevice.BOND_BONDED;
            } catch (final SecurityException e) {
                // No Bluetooth permission: pairing again could not help, so no
                // offer, and the streak of failed links starts again (as without a bond)
                LOG.warn("F91 cannot read the bond state: no Bluetooth permission", e);
                bonded = false;
            }
            final boolean offer = bondWatch().onLinkDown(status, bonded);
            LOG.info("F91 link down: status {} bonded {} failed links in a row {}",
                    status, bonded, bondWatch().failedLinks());
            if (offer) {
                LOG.warn("F91 watch seems to have lost its keys for this phone: offering to pair again");
                F91KeplerPairAgainReceiver.showNotification(getContext(), getDevice());
            }
            // A little later: Android may report a cancelled pairing only after
            // the link is down, and that takes this link's refusal back.
            pressHintHandler.removeCallbacksAndMessages(null);
            pressHintHandler.postDelayed(this::maybeShowPressHint, PRESS_HINT_DELAY_MS);
        }
    }

    private static final long PRESS_HINT_DELAY_MS = 2000;
    private final Handler pressHintHandler = new Handler(Looper.getMainLooper());

    /**
     * 3.3.7: a watch that already knows another phone pairs only after a short
     * press of the lower-left button on its Bluetooth screen. Only said for a
     * watch known to have that press (this link's DIS read, else the last one).
     */
    private void maybeShowPressHint() {
        final String fw = knownFirmware();
        if (!F91KeplerFirmware.hasPairingPress(fw)) {
            LOG.info("F91 no press hint: firmware {} has no pairing press", fw);
        } else if (bondWatch().takeRefusedPairing()) {
            LOG.warn("F91 watch refused to pair: showing the lower-left press hint");
            F91KeplerPairAgainReceiver.showPressHint(getContext(), getDevice());
        } else {
            LOG.info("F91 no press hint: {}", bondWatch().describe());
        }
    }

    /**
     * Android pairs with the watch on its own when the first encrypted read or
     * write goes out, so a refused pairing shows up only as BOND_BONDING to
     * BOND_NONE, not as a failed read or write. {@link F91KeplerBondReceiver}
     * hears it app-wide (also before this support exists) and calls this
     * support back when it came after the link was already down.
     */
    private final Runnable refusalListener = this::maybeShowPressHint;
    private boolean refusalListenerSet;

    /**
     * A link is up. Nothing once disposed: a late callback must not mark a
     * link up that no one will mark down. The listener goes in first, so an
     * older support disposed meanwhile no longer finds its own and leaves
     * this link alone (see clearRefusalListener).
     */
    private synchronized void onBondLinkUp() {
        if (liveDisposed) {
            return;
        }
        final F91KeplerBondWatch watch = bondWatch();
        // Locked on the per-watch object both supports share, so an older
        // support's clearRefusalListener runs wholly before or after this.
        synchronized (watch) {
            if (!refusalListenerSet) {
                F91KeplerBondReceiver.ensureRegistered(getContext());
                F91KeplerBondReceiver.setRefusalListener(getDevice().getAddress(), refusalListener);
                refusalListenerSet = true;
            }
            watch.onLinkUp();
        }
    }

    private synchronized void clearRefusalListener() {
        // Only while it is still ours: a newer support for the same watch may
        // already be connected, and its link must not be marked gone.
        if (refusalListenerSet && getDevice() != null) {
            final F91KeplerBondWatch watch = bondWatch();
            synchronized (watch) {   // see onBondLinkUp
                if (F91KeplerBondReceiver.clearRefusalListener(getDevice().getAddress(), refusalListener)) {
                    watch.onSupportGone();
                    LOG.info("F91 support closed: {}", watch.describe());
                }
            }
        }
        refusalListenerSet = false;
    }

    /** This link's firmware, else the version the watch reported last time. */
    @Nullable
    private String knownFirmware() {
        return connectedFw != null ? connectedFw : getDevice().getFirmwareVersion();
    }

    /**
     * ImageControl (A3F2) reads report {@code [valid][xor8]}, which is the watch's
     * own account of the image it is holding. Every image decision runs through
     * this one answer -- see {@link #reconcileImage}.
     */
    @Override
    public boolean onCharacteristicRead(final BluetoothGatt gatt,
                                        final BluetoothGattCharacteristic characteristic,
                                        final byte[] value, final int status) {
        if (status != BluetoothGatt.GATT_SUCCESS && bondWatch().onOperationStatus(status)) {
            watchStuckLink(gatt);
        }
        if (VoiceStream.CAPS.equals(characteristic.getUuid()) || VoiceStream.OWNER.equals(characteristic.getUuid())) {
            if (VoiceStream.CAPS.equals(characteristic.getUuid()) && status == BluetoothGatt.GATT_SUCCESS
                    && F91KeplerFirmware.atLeast(connectedFw,F91KeplerFirmware.MIN_VOICE)
                    && VoiceStream.supported(value,getMTU())) {
                closeVoice();
                voice = new VoiceLink(this,gatt.getDevice(),
                        () -> getDevice().isBusy() || transfers.isRunning(F91KeplerTransfer.IMAGE),this::voiceControl);
            }
            VoiceLink link = voice;
            if (link != null) link.readBack(characteristic.getUuid(),value,status == BluetoothGatt.GATT_SUCCESS,getMTU());
            return true;
        }
        if (DeviceInfoProfile.UUID_CHARACTERISTIC_FIRMWARE_REVISION_STRING.equals(characteristic.getUuid())) {
            // Before super: the profile reports (handleDeviceInfo) from within it.
            // A failed read leaves the old value in the profile: keep waiting.
            fwRevisionRead = status == BluetoothGatt.GATT_SUCCESS;
        }
        if (F91KeplerConstants.UUID_CHAR_DIAGNOSTICS.equals(characteristic.getUuid())) {
            onDiagnosticsRead(status == BluetoothGatt.GATT_SUCCESS ? value : null);
            return super.onCharacteristicRead(gatt, characteristic, value, status);
        }
        if (F91KeplerConstants.UUID_CHAR_MODE_ORDER.equals(characteristic.getUuid())) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                onModeOrderRead(value);
            } else {
                LOG.warn("F91 mode order read failed with status {}", status);
            }
            return true;
        }
        if (F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid()) && counterReadsLeft > 0) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                // Ours (transactions run one at a time): an alarm read waiting in the
                // queue must not take it for its own. The next poll reads again.
                LOG.warn("F91 counter read failed with status {}", status);
                counterReadsLeft = 0;
                return true;
            }
            if (value != null && value.length > 0 && value[0] == F91KeplerConstants.REC_COUNTER) {
                onCounterRead(value);
                return true;
            }
        }
        if (F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid()) && lapReadsLeft > 0) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                // As for a counter read: ours, and the last list stays.
                LOG.warn("F91 stopwatch lap read failed with status {}", status);
                endPendingReads();
                return true;
            }
            // Every other record read ends this one before it starts, so the answer is
            // ours; another type (the watch refused the select) spoils this read.
            onLapRead(value);
            return true;
        }
        if (F91KeplerConstants.UUID_CHAR_IMAGE_CONTROL.equals(characteristic.getUuid())) {
            reconcileImage(status == BluetoothGatt.GATT_SUCCESS ? value : null);
            return true;
        }
        if (F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid()) && alarmSoundInFlight) {
            final boolean ours = status != BluetoothGatt.GATT_SUCCESS
                    || (value != null && value.length > 0 && value[0] == F91KeplerConstants.REC_ALARM_SOUND);
            // Another record's answer: the alarm-sound read was dropped without a callback.
            onAlarmSoundRead(ours && status == BluetoothGatt.GATT_SUCCESS ? value : null);
            if (ours) {
                return true;
            }
        }
        if (F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid()) && chimeToneInFlight) {
            final boolean ours = status != BluetoothGatt.GATT_SUCCESS
                    || (value != null && value.length > 0 && value[0] == F91KeplerConstants.REC_EVENT_TONE);
            chimeToneInFlight = false;
            onChimeToneRead(ours && status == BluetoothGatt.GATT_SUCCESS ? value : null);
            if (ours) {
                return true;
            }
        }
        if (F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid()) && soundInFlight) {
            // The answer of the sound read on the air (transactions run one at a time).
            endSoundRead();
            onSoundCfgRead(status == BluetoothGatt.GATT_SUCCESS ? F91KeplerProtocol.soundCfg(value) : null);
            return true;
        }
        if (F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid())
                && alarmReadGen >= 0) {
            onAlarmSlotRead(status == BluetoothGatt.GATT_SUCCESS ? value : null);
            return true;
        }
        return super.onCharacteristicRead(gatt, characteristic, value, status);
    }

    /**
     * A rejected image write is the failure the commit checksum exists to catch,
     * and it also cancels the rest of its transaction -- so the verification read
     * queued behind it never runs. Report it here instead, so the upload still
     * gets its one retry and the user still hears about a persistent failure.
     */
    @Override
    public boolean onCharacteristicWrite(final BluetoothGatt gatt,
                                         final BluetoothGattCharacteristic characteristic,
                                         final int status) {
        if (status != BluetoothGatt.GATT_SUCCESS && bondWatch().onOperationStatus(status)) {
            watchStuckLink(gatt);
        }
        if (characteristic != null && (VoiceStream.COMMAND.equals(characteristic.getUuid())
                || VoiceStream.OWNER.equals(characteristic.getUuid()))) {
            VoiceLink link = voice;
            if (link != null && status != BluetoothGatt.GATT_SUCCESS) link.failure();
            return true;
        }
        // A refused 4-byte time zone is not a failed transfer: the 2-byte fallback below sends it.
        // Nor is the alert stop, which is no transfer at all (an early 3.3.2 rc may refuse it).
        final boolean alertStop = characteristic != null
                && F91KeplerConstants.UUID_CHAR_ALERT_EVENT.equals(characteristic.getUuid());
        if (alertStop && status != BluetoothGatt.GATT_SUCCESS) {
            LOG.warn("F91 watch refused the alert stop: status {}", status);
        }
        if (status != BluetoothGatt.GATT_SUCCESS && !alertStop && !(tzWideInFlight && characteristic != null
                && F91KeplerConstants.UUID_CHAR_TIMEZONE.equals(characteristic.getUuid())
                && (status == ATT_INVALID_VALUE_LENGTH || status == ATT_INVALID_VALUE))) {
            transfers.onOperationFailed();
            imageCheckPending = false;
        }
        if (status != BluetoothGatt.GATT_SUCCESS && characteristic != null
                && (F91KeplerConstants.UUID_CHAR_IMAGE_CHUNK.equals(characteristic.getUuid())
                    || F91KeplerConstants.UUID_CHAR_IMAGE_CONTROL.equals(characteristic.getUuid()))) {
            LOG.warn("F91 image write to {} failed with status {}", characteristic.getUuid(), status);
            reconcileImage(null);
        }
        if (status != BluetoothGatt.GATT_SUCCESS && characteristic != null
                && F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid())
                && counterReadsLeft > 0) {
            // As for a failed counter read: not the failure of a waiting alarm read.
            LOG.warn("F91 counter select failed with status {}", status);
            counterReadsLeft = 0;
            return super.onCharacteristicWrite(gatt, characteristic, status);
        }
        if (status != BluetoothGatt.GATT_SUCCESS && characteristic != null
                && F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid())
                && lapReadsLeft > 0) {
            LOG.warn("F91 stopwatch lap select failed with status {}", status);
            endPendingReads();
            return super.onCharacteristicWrite(gatt, characteristic, status);
        }
        if (status != BluetoothGatt.GATT_SUCCESS && characteristic != null
                && F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid())
                && alarmSoundInFlight) {
            LOG.warn("F91 alarm sound select failed with status {}", status);
            onAlarmSoundRead(null);
            return super.onCharacteristicWrite(gatt, characteristic, status);
        }
        if (status != BluetoothGatt.GATT_SUCCESS && characteristic != null
                && F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid())
                && chimeToneInFlight) {
            LOG.warn("F91 chime tone select failed with status {}", status);
            chimeToneInFlight = false;
            onChimeToneRead(null);
            return super.onCharacteristicWrite(gatt, characteristic, status);
        }
        if (status != BluetoothGatt.GATT_SUCCESS && characteristic != null
                && F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid())
                && soundInFlight) {
            // Our select failed; its read was cancelled with the rest of the transaction.
            LOG.warn("F91 sound settings select failed with status {}", status);
            endSoundRead();
            onSoundCfgRead(null);
            return super.onCharacteristicWrite(gatt, characteristic, status);
        }
        if (status != BluetoothGatt.GATT_SUCCESS && characteristic != null
                && F91KeplerConstants.UUID_CHAR_RECORD.equals(characteristic.getUuid())
                && alarmReadGen >= 0) {
            // A failed select cancels the reads queued behind it, so no read
            // answer would ever end the round: end it here, writing as before.
            LOG.warn("F91 alarm slot select failed with status {}", status);
            finishAlarmRead(false);
        }
        if (characteristic != null
                && F91KeplerConstants.UUID_CHAR_TIMEZONE.equals(characteristic.getUuid())
                && tzWideInFlight) {
            tzWideInFlight = false;
            if (status == ATT_INVALID_VALUE_LENGTH || status == ATT_INVALID_VALUE) {
                // A firmware without the wide form (wrong length) or one with a
                // narrower range: fall back to the clamped 2-byte value.
                LOG.warn("F91 watch refused the 4-byte time zone (status {}), sending 2 bytes", status);
                tzWideRefused = true;
                // As a TIME transfer: it ends the one the refusal cut short (its done
                // marker was skipped with the rest of that transaction).
                transfers.queue("set time zone (2 bytes)", F91KeplerTransfer.TIME, false,
                        builder -> addTimezone(builder, currentSecondsWest()));
            }
        }
        return super.onCharacteristicWrite(gatt, characteristic, status);
    }

    /** ATT error codes the TimeZone fallback reacts to. */
    private static final int ATT_INVALID_VALUE_LENGTH = 0x0D;
    private static final int ATT_INVALID_VALUE = 0x80;   // TI stack ATT_ERR_INVALID_VALUE

    private void handleBatteryInfo(final BatteryInfo info) {
        if (info == null) {
            return;
        }
        // A new event each time: it is stored on another thread, later.
        final GBDeviceEventBatteryInfo battery = new GBDeviceEventBatteryInfo();
        battery.level = (short) info.getPercentCharged();
        final float voltage = batteryVoltage;
        final boolean fresh = batteryVoltageFresh;
        batteryVoltageFresh = false;
        battery.voltage = fresh ? voltage : -1f;
        handleGBDeviceEvent(battery);
        if (!fresh && voltage > 0) {
            // A level change between two polls: the battery screen keeps the last
            // voltage, but it is not stored again as if it had just been measured.
            getDevice().setBatteryVoltage(voltage, 0);
            getDevice().sendDeviceUpdateIntent(getContext());
        }
    }

    private void handleDeviceInfo(final DeviceInfo info) {
        if (info == null) {
            return;
        }
        // The firmware DIS exposes the firmware-revision string (0x2A26) only;
        // hardware revision is absent, so leave versionCmd.hwVersion at its default.
        final String fw = info.getFirmwareRevision();
        // One report per characteristic read, and the profile keeps the last
        // connection's values: set up once, when THIS watch's version arrives.
        if (!fwRevisionRead || !F91KeplerFirmware.isNewReport(connectedFw, fw)) {
            return;
        }
        versionCmd.fwVersion = fw;
        connectedFw = fw;
        handleGBDeviceEvent(versionCmd);
        // DIS is read before the encrypted setup writes (see initializeDevice),
        // so the restores wait until those went through: on a link the watch
        // will not secure they would only start more refused pairings.
        runRestoresOnceInitialized();
    }

    /** Set when this link's setup writes went through; reset per connection. */
    private boolean linkInitialized;
    /** The version whose restores still wait for {@link #linkInitialized}. */
    @Nullable
    private String restoresPendingFw;

    private void runRestoresOnceInitialized() {
        final String fw;
        synchronized (this) {
            if (!linkInitialized) {
                restoresPendingFw = connectedFw;
                return;
            }
            fw = connectedFw;
            restoresPendingFw = null;
        }
        resendWideTimezone(fw);
        restorePhoneOwnedConfig(fw);
    }

    private void runPendingRestores() {
        final String fw;
        synchronized (this) {
            linkInitialized = true;
            fw = restoresPendingFw;
            restoresPendingFw = null;
        }
        if (fw != null) {
            resendWideTimezone(fw);
            restorePhoneOwnedConfig(fw);
        }
    }

    /**
     * initializeDevice builds the time zone write before DIS has reported, so
     * it always goes as the clamped 2-byte form. Once the version is known, send
     * the full offset to a firmware that takes it -- only when it was clamped.
     */
    private void resendWideTimezone(final String fw) {
        if (!GBApplication.getPrefs().syncTime()) {
            return;
        }
        final int secondsWest = currentSecondsWest();
        if (F91KeplerProtocol.timezoneFitsInt16(secondsWest)) {
            return;
        }
        if (!F91KeplerFirmware.atLeast(fw, F91KeplerFirmware.MIN_WIDE_TZ)) {
            LOG.warn("F91 time zone {} s west does not fit firmware {} (+-9 h 06 min); the watch shows it clamped",
                    secondsWest, fw);
            return;
        }
        // Its own transaction: a refused write must not cancel other restores.
        final TransactionBuilder builder = createTransactionBuilder("set time zone (4 bytes)");
        addTimezone(builder, secondsWest);
        builder.queue();
    }

    /**
     * Once the firmware version is known for THIS connection, put back the
     * settings that only the phone owns and that a reflash, SNV wipe or factory
     * reset on the watch would have lost -- the same reasoning as the sleep
     * window in initializeDevice, but gated on the version so an older firmware
     * without the characteristic is never written to (an ATT error in the init
     * transaction would abort it).
     *
     * Mode order: phone-owned once edited in the app, and the firmware skips the
     * SNV write when the order is unchanged, so re-sending it on every connect
     * costs nothing. Until then the watch's order is read and shown instead.
     * Brightness: only if it was changed while the watch was away (dirty flag),
     * because SW3 on the watch's Flashlight screen changes it too and a blind
     * re-push would undo that.
     */
    void restorePhoneOwnedConfig(final String fw) {
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final boolean hasModeOrder = F91KeplerFirmware.atLeast(fw, F91KeplerFirmware.MIN_MODE_ORDER_10);
        final boolean modesEdited = modesEdited();
        transfers.queue("restore phone-owned config", F91KeplerTransfer.SETTINGS, false, builder -> {
            if (hasModeOrder && modesEdited) {
                addModeOrder(builder);
            }
            if (prefs.getBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, false)
                    && F91KeplerFirmware.atLeast(fw, F91KeplerFirmware.MIN_BRIGHTNESS)) {
                addBrightness(builder);
                // Cleared once the watch took it, so a failed write tries again next connect.
                builder.run(() -> prefs.edit().putBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, false).apply());
            }
        });
        if (hasModeOrder && !modesEdited) {
            readModeOrder();
        }
        if (fw != null && !F91KeplerFirmware.has31(fw)) {
            // The single alarm switched itself off if it rang while the phone was away
            legacyAlarmHandler.post(() -> syncLegacyAlarm(null, false));
        }
        if (F91KeplerFirmware.has31(fw)) {
            prefs.edit().remove(F91KeplerConstants.PREF_LEGACY_ARMED_AT)
                    .remove(F91KeplerConstants.PREF_LEGACY_ONCE_POS)
                    .remove(F91KeplerConstants.PREF_LEGACY_ONCE_HM).apply();
            // Its own transaction: a refused 3.1 write must not cancel the
            // restores above. All of it is phone-owned and cheap to repeat --
            // the watch skips the flash write for an unchanged value.
            if (F91KeplerFirmware.hasSecondZone(fw)) {
                queueSecondZone(false);   // before the UiOptions below set its bit again
            }
            transfers.queue("restore 3.1 config", F91KeplerTransfer.SETTINGS, false, b31 -> {
                addUiOptions(b31);
                addCounterNames(b31);
                addForecastAndSun(b31);
            });
            if (F91KeplerFirmware.has32(fw)) {
                soundAdopt = true;
                readSoundCfg();             // before the alarm reads
                // Changed while away: written; else the watch's snooze is shown.
                readAlarmSounds();
            }
            // The slots last, and only after reading them: a one-shot that rang
            // while the phone was away is off on the watch, and writing the
            // app's list blindly would re-arm it for tomorrow.
            readAlarmSlots(true, false);
        }
    }

    // --- Sound (firmware 3.2) ------------------------------------------------

    private boolean has32() {
        return F91KeplerFirmware.has32(connectedFw);
    }

    private boolean soundReadDue() {
        synchronized (soundWriteKeys) {
            return soundReadsPending > 0;
        }
    }

    // --- Snooze length (ALARM_SOUND, firmware 3.2) ----------------------------

    private void markSnoozeDirty() {
        GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                .putBoolean(F91KeplerConstants.PREF_SOUND_SNOOZE_DIRTY, true).apply();
    }

    /** Select + read the five ALARM_SOUND records; onAlarmSoundRead writes the snooze back. */
    private void readAlarmSounds() {
        if (alarmSoundInFlight) {
            return;
        }
        final TransactionBuilder builder = createTransactionBuilder("read alarm sounds");
        builder.run(() -> {
            synchronized (alarmSounds) {
                java.util.Arrays.fill(alarmSounds, null);
                alarmSoundsGot = 0;
            }
            endPendingReads();
            alarmSoundInFlight = true;
        });
        for (int i = 0; i < F91KeplerConstants.ALARM_SLOTS_31; i++) {
            builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                          F91KeplerProtocol.record(F91KeplerConstants.REC_ALARM_SOUND, i, new byte[0]));
            builder.read(F91KeplerConstants.UUID_CHAR_RECORD);
        }
        if (F91KeplerFirmware.hasToneChoice(connectedFw)) {
            // Reached only when the five went through; onChimeToneRead adopts or writes it.
            builder.run(() -> chimeToneInFlight = true);
            builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                          F91KeplerProtocol.record(F91KeplerConstants.REC_EVENT_TONE,
                                                   F91KeplerConstants.EVENT_HOURLY_CHIME, new byte[0]));
            builder.read(F91KeplerConstants.UUID_CHAR_RECORD);
        }
        builder.queue();
    }

    /** A tone setting as a toneRef; anything not offered falls back to {@code def}. */
    private static int toneSetting(final SharedPreferences prefs, final String key, final int def) {
        try {
            final int t = Integer.parseInt(prefs.getString(key, String.valueOf(def)));
            return F91KeplerConstants.isToneChoice(t) ? t : def;
        } catch (final NumberFormatException e) {
            return def;
        }
    }

    /**
     * The hourly chime's tone as the watch has it (null: failed). A change made here
     * while the watch was away is written; otherwise the watch's tone is shown.
     */
    private void onChimeToneRead(final byte[] value) {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (prefs.getBoolean(F91KeplerConstants.PREF_SOUND_CHIME_TONE_DIRTY, false)) {
            writeChimeTone(false);
            return;
        }
        final int read = F91KeplerProtocol.eventToneRead(value, F91KeplerConstants.EVENT_HOURLY_CHIME);
        final int tone = read < 0 ? read : F91KeplerConstants.resolveTone(read, F91KeplerConstants.TONE_CHIME_DEFAULT);
        if (tone < 0) {
            LOG.warn("F91 chime tone read failed; the setting stays as it is");
        } else if (F91KeplerConstants.isToneChoice(tone)) {
            evaluateGBDeviceEvent(new GBDeviceEventUpdatePreferences(
                    F91KeplerConstants.PREF_SOUND_CHIME_TONE, String.valueOf(tone)));
        }
    }

    /** EVENT_TONE 0 from the setting (and, when picked just now, the tone played once after it). */
    private void writeChimeTone(final boolean play) {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final String written = prefs.getString(F91KeplerConstants.PREF_SOUND_CHIME_TONE,
                String.valueOf(F91KeplerConstants.TONE_CHIME_DEFAULT));
        final int tone = toneSetting(prefs, F91KeplerConstants.PREF_SOUND_CHIME_TONE,
                F91KeplerConstants.TONE_CHIME_DEFAULT);
        transfers.queue("set hourly chime tone", F91KeplerTransfer.SOUNDS, true, builder -> {
            builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                          F91KeplerProtocol.eventTone(F91KeplerConstants.EVENT_HOURLY_CHIME, tone));
            builder.run(() -> {
                if (written.equals(prefs.getString(F91KeplerConstants.PREF_SOUND_CHIME_TONE,
                        String.valueOf(F91KeplerConstants.TONE_CHIME_DEFAULT)))) {
                    prefs.edit().putBoolean(F91KeplerConstants.PREF_SOUND_CHIME_TONE_DIRTY, false).apply();
                }
            });
        });
        if (play) {
            // Its own transaction: a refused preview (the watch is ringing) is not a failed setting.
            previewTone(tone);
        }
    }

    /** Plays a just-picked tone once on the watch. */
    private void previewTone(final int tone) {
        final TransactionBuilder builder = createTransactionBuilder("preview tone");
        builder.write(F91KeplerConstants.UUID_CHAR_RECORD, F91KeplerProtocol.soundPlay((byte) tone));
        builder.queue();
    }

    /**
     * One ALARM_SOUND answer (null: failed). After all five, each alarm is written back with
     * the chosen snooze and its own tone and escalation. A failure keeps the change for the
     * next connect.
     */
    private void onAlarmSoundRead(final byte[] value) {
        final byte[][] got;
        synchronized (alarmSounds) {
            final byte[] p = F91KeplerProtocol.alarmSound(value, alarmSoundsGot);
            if (p == null) {
                alarmSoundInFlight = false;
                LOG.warn("F91 alarm sound read failed; a pending snooze change goes after the next connect");
                return;
            }
            alarmSounds[alarmSoundsGot++] = p;
            if (alarmSoundsGot < alarmSounds.length) {
                return;
            }
            alarmSoundInFlight = false;
            got = alarmSounds.clone();
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final boolean snoozeDirty = prefs.getBoolean(F91KeplerConstants.PREF_SOUND_SNOOZE_DIRTY, false);
        final boolean tones = F91KeplerFirmware.hasToneChoice(connectedFw);
        final boolean toneDirty = tones && prefs.getBoolean(F91KeplerConstants.PREF_SOUND_ALARM_TONE_DIRTY, false);
        // Not changed here: show the watch's value when all five alarms share it
        // (the companion app can set them one by one).
        if (!snoozeDirty) {
            final int first = got[0][1] & 0xFF;
            boolean same = true;
            for (final byte[] p : got) {
                same &= (p[1] & 0xFF) == first;
            }
            if (same && (first == 0 || first == 5 || first == 9 || first == 15)) {   // the list's values
                evaluateGBDeviceEvent(new GBDeviceEventUpdatePreferences(
                        F91KeplerConstants.PREF_SOUND_SNOOZE, String.valueOf(first)));
            }
        }
        if (tones && !toneDirty) {
            final int def = F91KeplerConstants.TONE_ALARM_DEFAULT;
            final int first = F91KeplerConstants.resolveTone(got[0][0] & 0xFF, def);
            boolean same = true;
            for (final byte[] p : got) {
                same &= F91KeplerConstants.resolveTone(p[0] & 0xFF, def) == first;
            }
            if (same && F91KeplerConstants.isToneChoice(first)) {
                evaluateGBDeviceEvent(new GBDeviceEventUpdatePreferences(
                        F91KeplerConstants.PREF_SOUND_ALARM_TONE, String.valueOf(first)));
            }
        }
        if (!snoozeDirty && !toneDirty) {
            return;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(prefs.getString(F91KeplerConstants.PREF_SOUND_SNOOZE, "9"));
        } catch (final NumberFormatException e) {
            parsed = 9;
        }
        final int minutes = snoozeDirty ? parsed : -1;
        final String written = String.valueOf(parsed);
        final String toneWritten = prefs.getString(F91KeplerConstants.PREF_SOUND_ALARM_TONE,
                String.valueOf(F91KeplerConstants.TONE_ALARM_DEFAULT));
        final int tone = toneDirty ? toneSetting(prefs, F91KeplerConstants.PREF_SOUND_ALARM_TONE,
                F91KeplerConstants.TONE_ALARM_DEFAULT) : -1;
        transfers.queue("set alarm sounds", F91KeplerTransfer.SOUNDS, true, builder -> {
            for (int i = 0; i < got.length; i++) {
                builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                              F91KeplerProtocol.alarmSoundWrite(i, got[i], tone, minutes));
            }
            // Done only when all five went through: a failed write or a dropped link aborts
            // the transaction before this, and the change stays for the next connect.
            builder.run(() -> {
                // Changed again while these went out: that change keeps the flag (its own read follows).
                final SharedPreferences.Editor e = prefs.edit();
                if (snoozeDirty && written.equals(prefs.getString(F91KeplerConstants.PREF_SOUND_SNOOZE, "9"))) {
                    e.putBoolean(F91KeplerConstants.PREF_SOUND_SNOOZE_DIRTY, false);
                }
                if (toneDirty && toneWritten.equals(prefs.getString(F91KeplerConstants.PREF_SOUND_ALARM_TONE,
                        String.valueOf(F91KeplerConstants.TONE_ALARM_DEFAULT)))) {
                    e.putBoolean(F91KeplerConstants.PREF_SOUND_ALARM_TONE_DIRTY, false);
                }
                e.apply();
            });
        });
    }

    private void endSoundRead() {
        soundInFlight = false;
        synchronized (soundWriteKeys) {
            if (soundReadsPending > 0) {
                soundReadsPending--;
            }
        }
    }

    private void readSoundCfg() {
        synchronized (soundWriteKeys) {
            soundReadsPending++;
        }
        final TransactionBuilder builder = createTransactionBuilder("read sound settings");
        builder.run(() -> {
            endPendingReads();
            soundInFlight = true;
        });
        builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                      F91KeplerProtocol.record(F91KeplerConstants.REC_SOUND_CFG, 0, new byte[0]));
        builder.read(F91KeplerConstants.UUID_CHAR_RECORD);
        builder.queue();
    }

    /**
     * The watch's sound settings. Normally they win: silent mode can be switched
     * on the watch, and the companion app may have set them. Only a switch the
     * user changed here while the watch was away is written back.
     */
    private void onSoundCfgRead(final byte[] cfg) {
        final java.util.List<String> keys;
        synchronized (soundWriteKeys) {
            keys = new java.util.ArrayList<>(soundWriteKeys);
            soundWriteKeys.clear();
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (cfg == null) {
            LOG.warn("F91 sound settings read failed; the sound switches stay as they are");
            soundAdopt = false;
            // Not lost: the next 3.2 connect reads the watch and writes these.
            addSoundDirty(prefs, keys);
            return;
        }
        soundCfg = cfg;
        final boolean adopt = soundAdopt;
        soundAdopt = false;
        if (adopt) {
            // Only the switches changed here while away go back; the rest is the watch's.
            for (final String k : prefs.getStringSet(F91KeplerConstants.PREF_SOUND_DIRTY_KEYS,
                                                     java.util.Collections.emptySet())) {
                if (!keys.contains(k)) {
                    keys.add(k);
                }
            }
            prefs.edit().remove(F91KeplerConstants.PREF_SOUND_DIRTY_KEYS).apply();
        }
        if (adopt) {
            // The watch's values, except a switch the user is changing right now. Sent as an
            // event: it stores them and tells the settings screen, whose customizer
            // (onDeviceChanged) then shows them.
            final int f = F91KeplerProtocol.soundFlags(cfg);
            final GBDeviceEventUpdatePreferences ev = new GBDeviceEventUpdatePreferences();
            adoptSwitch(ev, keys, F91KeplerConstants.PREF_SOUND_MUTE, f, F91KeplerConstants.SND_SILENT);
            adoptSwitch(ev, keys, F91KeplerConstants.PREF_SOUND_CALL, f, F91KeplerConstants.SND_CALL);
            adoptSwitch(ev, keys, F91KeplerConstants.PREF_SOUND_TEXT, f, F91KeplerConstants.SND_TEXT);
            adoptSwitch(ev, keys, F91KeplerConstants.PREF_SOUND_LOWBATT, f, F91KeplerConstants.SND_LOWBATT);
            adoptSwitch(ev, keys, F91KeplerConstants.PREF_SOUND_LOST, f, F91KeplerConstants.SND_LOST);
            evaluateGBDeviceEvent(ev);
        }
        if (!keys.isEmpty()) {
            writeSoundSwitches(keys);       // changes while connected: only their own bits
        }
    }

    private static void adoptSwitch(final GBDeviceEventUpdatePreferences ev, final java.util.List<String> pending,
                                    final String key, final int flags, final int bit) {
        if (!pending.contains(key)) {
            ev.withPreference(key, (flags & bit) != 0);
        }
    }

    /** The given switches into the freshly read SOUND_CFG; every other bit stays the watch's. */
    private void writeSoundSwitches(final java.util.List<String> keys) {
        final byte[] cfg = soundCfg;
        if (cfg == null) {
            return;
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        int flags = F91KeplerProtocol.soundFlags(cfg);
        for (final String key : keys) {
            switch (key) {
                case F91KeplerConstants.PREF_SOUND_MUTE:
                    flags = F91KeplerProtocol.soundFlagWith(flags, F91KeplerConstants.SND_SILENT, prefs.getBoolean(key, false));
                    break;
                case F91KeplerConstants.PREF_SOUND_CALL:
                    flags = F91KeplerProtocol.soundFlagWith(flags, F91KeplerConstants.SND_CALL, prefs.getBoolean(key, true));
                    break;
                case F91KeplerConstants.PREF_SOUND_TEXT:
                    flags = F91KeplerProtocol.soundFlagWith(flags, F91KeplerConstants.SND_TEXT, prefs.getBoolean(key, true));
                    break;
                case F91KeplerConstants.PREF_SOUND_LOWBATT:
                    flags = F91KeplerProtocol.soundFlagWith(flags, F91KeplerConstants.SND_LOWBATT, prefs.getBoolean(key, false));
                    break;
                case F91KeplerConstants.PREF_SOUND_LOST:
                    if (F91KeplerFirmware.hasLostAlert(connectedFw)) {   // 3.2.1: false beeps after radio-off
                        flags = F91KeplerProtocol.soundFlagWith(flags, F91KeplerConstants.SND_LOST, prefs.getBoolean(key, false));
                    }
                    break;
                default:
                    break;
            }
        }
        writeSoundCfg(cfg, flags);
    }

    private static void addSoundDirty(final SharedPreferences prefs, final java.util.Collection<String> keys) {
        if (keys.isEmpty()) {
            return;
        }
        final java.util.Set<String> dirty = new java.util.HashSet<>(
                prefs.getStringSet(F91KeplerConstants.PREF_SOUND_DIRTY_KEYS, java.util.Collections.emptySet()));
        dirty.addAll(keys);
        prefs.edit().putStringSet(F91KeplerConstants.PREF_SOUND_DIRTY_KEYS, dirty).apply();
    }

    private void writeSoundCfg(final byte[] cfg, final int flags) {
        final byte[] frame = F91KeplerProtocol.soundCfgWrite(cfg, flags);
        soundCfg = java.util.Arrays.copyOfRange(frame, 2, frame.length);
        transfers.queue("set sound switches", F91KeplerTransfer.SOUNDS, true,
                        builder -> builder.write(F91KeplerConstants.UUID_CHAR_RECORD, frame));
    }

    /** True when this connection's firmware is known to have the 3.1 surface. */
    private boolean has31() {
        return F91KeplerFirmware.has31(connectedFw);
    }

    /**
     * Text for the watch's 5x7 font, folded with the firmware's own table:
     * symbols without a look-alike pass through for the watch to box from
     * 3.1.14, and become '?' before it (older firmware draws stray pixels).
     */
    private String forWatch(final String text) {
        return F91KeplerText.fold(text, F91KeplerFirmware.atLeast(connectedFw, F91KeplerFirmware.MIN_TEXT_FOLD));
    }

    // --- Time ---------------------------------------------------------------

    @Override
    public void onSetTime() {
        transfers.queue("set time", F91KeplerTransfer.TIME, false, this::addSetTime);
    }

    private void addSetTime(final TransactionBuilder builder) {
        final long nowMillis = System.currentTimeMillis();
        builder.write(F91KeplerConstants.UUID_CHAR_TIME, F91KeplerProtocol.time(nowMillis / 1000L));
        addTimezone(builder, secondsWestAt(nowMillis));
    }

    private static int currentSecondsWest() {
        return secondsWestAt(System.currentTimeMillis());
    }

    private static int secondsWestAt(final long nowMillis) {
        // Java's getOffset() returns ms EAST of UTC (incl. DST); firmware stores
        // signed seconds WEST of UTC, so negate. Mirrors the companion app's
        // TimeSyncScheduler — the convention this firmware renders correctly.
        return -(TimeZone.getDefault().getOffset(nowMillis) / 1000);
    }

    /**
     * The 4-byte form only to a watch that has said it runs 3.3.2+ on THIS link
     * (an older one refuses it); else the 2-byte form, clamped to +-9 h 06 min.
     */
    private void addTimezone(final TransactionBuilder builder, final int secondsWest) {
        if (!tzWideRefused && F91KeplerFirmware.atLeast(connectedFw, F91KeplerFirmware.MIN_WIDE_TZ)) {
            tzWideInFlight = true;
            builder.write(F91KeplerConstants.UUID_CHAR_TIMEZONE, F91KeplerProtocol.timezoneWestWide(secondsWest));
            return;
        }
        if (!F91KeplerProtocol.timezoneFitsInt16(secondsWest) && connectedFw != null) {
            LOG.warn("F91 time zone {} s west does not fit firmware {} (+-9 h 06 min); sent clamped",
                    secondsWest, connectedFw);
        }
        builder.write(F91KeplerConstants.UUID_CHAR_TIMEZONE, F91KeplerProtocol.timezoneWest(secondsWest));
    }

    private void addTimeMode(final TransactionBuilder builder) {
        builder.write(F91KeplerConstants.UUID_CHAR_TIME_MODE, F91KeplerProtocol.timeMode(is24HourMode()));
    }

    private void addDst(final TransactionBuilder builder) {
        // Always 0. The offset written by addSetTime already includes summer time
        // (TimeZone.getOffset), and the firmware adds one more hour on top when
        // this flag is 1 -- the old user switch therefore put the face an hour
        // ahead. Writing 0 on every connect also clears a stale 1 left by that
        // switch. The iOS app does the same.
        builder.write(F91KeplerConstants.UUID_CHAR_DST, F91KeplerProtocol.dst(false));
    }

    private boolean is24HourMode() {
        final String pref = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress())
                .getString(DeviceSettingsPreferenceConst.PREF_TIMEFORMAT,
                        DeviceSettingsPreferenceConst.PREF_TIMEFORMAT_AUTO);
        if (DeviceSettingsPreferenceConst.PREF_TIMEFORMAT_24H.equals(pref)) {
            return true;
        }
        if (DeviceSettingsPreferenceConst.PREF_TIMEFORMAT_12H.equals(pref)) {
            return false;
        }
        return DateFormat.is24HourFormat(getContext());
    }

    // --- Notifications ------------------------------------------------------

    @Override
    public void onNotification(final NotificationSpec notificationSpec) {
        final F91KeplerNotificationTracker.Category category = categorize(notificationSpec);
        // A NotificationListener notification may already be gone again
        // (dismissed while a cached copy waited for the reconnect): then it
        // still pops up, but leaves no mark and no history entry behind.
        final boolean fromListener = NotificationListener.isPostedNotification(notificationSpec.getId());
        final String key = notificationSpec.getKey() != null ? notificationSpec.getKey() : "";
        dropOldNotifications();
        if (!fromListener) {
            notificationTracker.addUntracked(notificationSpec.getId(), category, SystemClock.elapsedRealtime());
            addRecent(notificationSpec);
            // a listener id that fell out of the listener's window is untracked now
            listenerNotificationIds.remove(notificationSpec.getId());
            scheduleNotificationExpiry();
        } else if (isStillShowing(notificationSpec.getId(), key)) {
            notificationTracker.add(notificationSpec.getId(), category);
            addRecent(notificationSpec);
            listenerNotificationIds.put(notificationSpec.getId(), key);
        }

        final TransactionBuilder builder = createTransactionBuilder("notification");
        builder.write(F91KeplerConstants.UUID_CHAR_NOTIFICATION_BAR, notificationTracker.bitmask());

        if (isNotificationPopupEnabled()) {
            final String sender = StringUtils.firstNonBlank(
                    notificationSpec.getSender(), notificationSpec.getTitle(), notificationSpec.getSourceName());
            if (StringUtils.isNotBlank(sender)) {
                // Split-tile popup: send the app label (sourceName) + sender so the
                // watch can show "<app> / <sender> / TEXT". The serializer keeps the
                // whole payload within the characteristic's byte budget.
                final String app = StringUtils.firstNonBlank(notificationSpec.getSourceName(), "");
                builder.write(F91KeplerConstants.UUID_CHAR_INCOMING_TEXT,
                              F91KeplerProtocol.incomingTextPopup(forWatch(app), forWatch(sender)));
            }
        }
        addRecentNotifications(builder);   // push the updated history list to the watch
        builder.queue();
    }

    @Override
    public void onDeleteNotification(final int id) {
        notificationTracker.remove(id);
        removeRecent(id);
        listenerNotificationIds.remove(id);
        final TransactionBuilder builder = createTransactionBuilder("delete notification");
        builder.write(F91KeplerConstants.UUID_CHAR_NOTIFICATION_BAR, notificationTracker.bitmask());
        addRecentNotifications(builder);   // reflect the dismissal in the history list
        builder.queue();
    }

    // --- Notification history (Notifications mode) --------------------------

    private void addRecent(final NotificationSpec spec) {
        final String app = StringUtils.firstNonBlank(spec.getSourceName(), "");
        final String sender = StringUtils.firstNonBlank(spec.getSender(), spec.getTitle(), "notification");
        synchronized (recent) {
            removeRecent(spec.getId());                    // de-dupe by id
            recent.add(0, new RecentNotif(spec.getId(), app, sender, nextToken()));   // newest first
            while (recent.size() > F91_RECENT_MAX) {
                recent.remove(recent.size() - 1);
            }
        }
    }

    /**
     * Notifications from other sources than the listener (SMS receiver,
     * intents) are hardly ever reported dismissed: after a day they no longer
     * keep the mark lit or stay in the history.
     */
    private boolean dropOldNotifications() {
        final List<Integer> expired = notificationTracker.expire(SystemClock.elapsedRealtime());
        for (final int id : expired) {
            removeRecent(id);
        }
        return !expired.isEmpty();
    }

    private final Handler notificationExpiryHandler = new Handler(Looper.getMainLooper());

    /**
     * Also ends them while the watch stays connected without new notifications.
     * Hourly, because a delayed post does not count the time the phone sleeps.
     */
    private void scheduleNotificationExpiry() {
        notificationExpiryHandler.removeCallbacksAndMessages(null);
        notificationExpiryHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (dropOldNotifications() && getDevice().isInitialized()) {
                    final TransactionBuilder builder = createTransactionBuilder("expire old notifications");
                    builder.write(F91KeplerConstants.UUID_CHAR_NOTIFICATION_BAR, notificationTracker.bitmask());
                    addRecentNotifications(builder);
                    builder.queue();
                }
                if (notificationTracker.hasUntracked()) {
                    notificationExpiryHandler.postDelayed(this, NOTIFICATION_EXPIRY_CHECK_MS);
                }
            }
        }, NOTIFICATION_EXPIRY_CHECK_MS);
    }

    private static final long NOTIFICATION_EXPIRY_CHECK_MS = 60 * 60 * 1000L;

    private void dropInactiveNotifications() {
        dropOldNotifications();
        Set<String> phoneKeys = null;
        boolean phoneKeysRead = false;   // read once, and only if needed
        for (final Iterator<Map.Entry<Integer, String>> it = listenerNotificationIds.entrySet().iterator(); it.hasNext(); ) {
            final Map.Entry<Integer, String> e = it.next();
            Boolean showing = listenerVouches(e.getKey());
            if (showing == null) {
                if (!phoneKeysRead) {
                    phoneKeys = phoneNotificationKeys();
                    phoneKeysRead = true;
                }
                showing = phoneKeys == null || phoneKeys.contains(e.getValue());
            }
            if (!showing) {
                notificationTracker.remove(e.getKey());
                removeRecent(e.getKey());
                it.remove();
            }
        }
    }

    /**
     * Whether a NotificationListener notification is still on the phone. The
     * running listener vouches for the ids it posted. Older ones (posted before
     * the listener restarted, or beyond its id window) are looked up by key in
     * the phone's list; when that cannot be read (no listener bound) the answer
     * is yes, so nothing is dropped and the next connect checks again.
     */
    private static boolean isStillShowing(final int id, final String key) {
        final Boolean showing = listenerVouches(id);
        if (showing != null) {
            return showing;
        }
        final Set<String> keys = phoneNotificationKeys();
        return keys == null || keys.contains(key);
    }

    /** Whether the running listener says the id is showing; null if it cannot tell. */
    @Nullable
    private static Boolean listenerVouches(final int id) {
        if (NotificationListener.isNotificationActive(id)) {
            return true;
        }
        // Asked after the active check: a restarting listener stops vouching
        // for its ids before it empties its active list.
        if (NotificationListener.isPostedByRunningListener(id)) {
            return false;
        }
        return null;
    }

    /** The keys of the notifications the phone shows now, or null if no listener is bound. */
    @Nullable
    private static Set<String> phoneNotificationKeys() {
        final NotificationListener listener = NotificationListener.getRunning();
        if (listener == null) {
            return null;
        }
        try {
            final StatusBarNotification[] sbns = listener.getActiveNotifications();
            if (sbns == null) {
                return null;
            }
            final Set<String> keys = new HashSet<>();
            for (final StatusBarNotification sbn : sbns) {
                keys.add(sbn.getKey());
            }
            return keys;
        } catch (final RuntimeException e) {   // SecurityException while not bound
            LOG.debug("Cannot read the phone's notifications", e);
            return null;
        }
    }

    /** A token 1-255 no entry in {@link #recent} holds (caller holds the lock). */
    private int nextToken() {
        for (int i = 0; i < 255; i++) {
            lastToken = lastToken % 255 + 1;
            boolean used = false;
            for (final RecentNotif r : recent) {
                if (r.token == lastToken) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                return lastToken;
            }
        }
        return lastToken;   // unreachable: the list holds at most F91_RECENT_MAX entries
    }

    /** Firmware 3.3.4: the watch reports dismissals and takes tokens in NotificationEntry. */
    private boolean hasDismissNotify() {
        return getCharacteristic(F91KeplerConstants.UUID_CHAR_NOTIFICATION_DISMISS) != null;
    }

    /**
     * The user dismissed a history entry on the watch: dismiss the phone
     * notification it stands for, and drop it here right away. Not every entry
     * can be dismissed on the phone (an ongoing one, an SMS, one the listener no
     * longer knows), and its entry must not come back on the next push; when the
     * phone does dismiss it, the second removal finds nothing to do.
     */
    private void handleWatchDismiss(final byte[] value) {
        final int token = F91KeplerProtocol.dismissToken(value);
        if (token == 0) {
            return;
        }
        Integer id = null;
        synchronized (recent) {
            for (final RecentNotif r : recent) {
                if (r.token == token) {
                    id = r.id;
                    break;
                }
            }
        }
        if (id == null) {
            LOG.info("F91 watch dismissed token {}, which no current notification holds", token);
            return;
        }
        LOG.info("F91 watch dismissed notification {}", id);
        final GBDeviceEventNotificationControl ev = new GBDeviceEventNotificationControl();
        ev.event = GBDeviceEventNotificationControl.Event.DISMISS;
        ev.handle = id;
        handleGBDeviceEvent(ev);
        final int dismissed = id;
        alertHandler.post(() -> onDeleteNotification(dismissed));   // main thread, like GB's own removals
    }

    private void removeRecent(final int id) {
        synchronized (recent) {
            for (final Iterator<RecentNotif> it = recent.iterator(); it.hasNext(); ) {
                if (it.next().id == id) {
                    it.remove();
                    break;
                }
            }
        }
    }

    /** Push the current top-N recent notifications (or a clear when empty) to the
     *  watch's NotificationEntry char. */
    /** The face's notification mark and the history list, as the phone has them now. */
    private void addNotificationState(final TransactionBuilder builder) {
        builder.write(F91KeplerConstants.UUID_CHAR_NOTIFICATION_BAR, notificationTracker.bitmask());
        addRecentNotifications(builder);
    }

    private void addRecentNotifications(final TransactionBuilder builder) {
        final List<RecentNotif> snapshot;
        synchronized (recent) {
            snapshot = new ArrayList<>(recent);
        }
        final int total = snapshot.size();
        final boolean tokens = hasDismissNotify();
        if (total == 0) {
            builder.write(F91KeplerConstants.UUID_CHAR_NOTIFICATION_ENTRY,
                          F91KeplerProtocol.notificationEntry(0, 0, "", ""));
            return;
        }
        for (int i = 0; i < total; i++) {
            final RecentNotif e = snapshot.get(i);
            builder.write(F91KeplerConstants.UUID_CHAR_NOTIFICATION_ENTRY,
                          F91KeplerProtocol.notificationEntry(i, total, forWatch(e.app), forWatch(e.sender),
                                                              tokens ? e.token : 0));
        }
    }

    private static F91KeplerNotificationTracker.Category categorize(final NotificationSpec spec) {
        final NotificationType type = spec.getType();
        if (type == null) {
            return F91KeplerNotificationTracker.Category.TEXT;
        }
        if (type == NotificationType.GENERIC_EMAIL || type.name().contains("MAIL")) {
            return F91KeplerNotificationTracker.Category.EMAIL;
        }
        if (type == NotificationType.GENERIC_PHONE) {
            // Live calls arrive via onSetCallState; a GENERIC_PHONE notification
            // is typically a missed-call / voicemail alert.
            return F91KeplerNotificationTracker.Category.MISSED_CALL;
        }
        return F91KeplerNotificationTracker.Category.TEXT;
    }

    /**
     * Whether a notification should raise the watch's full-screen sender popup.
     *
     * Defaults to TRUE, and the default matters more than it looks: the popup path
     * is the only one that powers the OLED, so with this off a text notification
     * writes the status bar and leaves the panel dark. Measured on the HIL rig with
     * the panel off: a bar write settles at 3.4 uA (dark), a popup write draws
     * 2365 uA (lit) — a 700x difference that is simply "the screen came on or it
     * did not". A watch that never lights up for a message reads as broken, which
     * is exactly how this was reported (kepler-gadgetbridge #2). Incoming calls are
     * deliberately NOT gated by this preference, so calls used to wake the screen
     * while texts did not — the inconsistency that made it look like a defect.
     *
     * The cost is affordable: one popup is 2.63 uAh, and the realistic-wear budget
     * in FW91 docs/POWER_PLAN.md 9.4 already counts 50 notifications a day as
     * lighting the panel.
     *
     * The default itself lives in {@link F91KeplerConstants#PREF_NOTIFICATION_POPUP_DEFAULT}
     * so that it can be pinned against android:defaultValue in
     * res/xml/devicesettings_f91kepler.xml by a unit test: the XML governs the
     * switch's initial position, this fallback governs behaviour before the settings
     * screen has ever been opened, and the two disagreeing is a silent behaviour
     * change of exactly the kind this issue was.
     */
    private boolean isNotificationPopupEnabled() {
        return GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress())
                .getBoolean(F91KeplerConstants.PREF_NOTIFICATION_POPUP,
                        F91KeplerConstants.PREF_NOTIFICATION_POPUP_DEFAULT);
    }

    // --- Calls --------------------------------------------------------------

    @Override
    public void onSetCallState(final CallSpec callSpec) {
        if (callSpec.getCommand() != CallSpec.CALL_INCOMING) {
            // The watch auto-clears the popup after ~5s; nothing to do on accept/end.
            return;
        }
        final String name = StringUtils.firstNonBlank(callSpec.getName(), callSpec.getNumber());
        final TransactionBuilder builder = createTransactionBuilder("incoming call");
        builder.write(F91KeplerConstants.UUID_CHAR_INCOMING_CALL, F91KeplerProtocol.contactName(forWatch(name)));
        builder.queue();
    }

    // --- Weather ------------------------------------------------------------

    @Override
    public void onSendWeather() {
        sendWeather(false);
    }

    private void sendWeather(final boolean byUser) {
        transfers.queue("send weather", F91KeplerTransfer.WEATHER, byUser, builder -> {
            addWeather(builder);
            if (has31()) {
                addForecastAndSun(builder);
            }
        });
        // With the weather, as the firmware notes say: the zone record knows only
        // the next DST change, so a phone that stays connected for months
        // refreshes it here.
        final byte[] zone = secondZonePayload();
        if (zone != null) {
            transfers.queue("refresh second zone", F91KeplerTransfer.SETTINGS, false, builder ->
                    builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                                  F91KeplerProtocol.record(F91KeplerConstants.REC_ZONE, 0, zone)));
        }
    }

    /**
     * Append the current cached weather (if any) to a transaction. Shared by
     * {@link #onSendWeather()} and {@link #initializeDevice} so a reconnect
     * restores the watch's volatile weather. No-op when GB has no weather yet.
     */
    private void addWeather(final TransactionBuilder builder) {
        final WeatherSpec weatherSpec = Weather.getWeatherSpec();
        if (weatherSpec == null) {
            return;
        }
        // GB stores temperatures in Kelvin; the watch shows a bare integer in the
        // user's unit (no C/F letter on the face), so convert here per the
        // measurement-system preference.
        final int temp = F91KeplerProtocol.tempInUnit(weatherSpec.getCurrentTemp(), useFahrenheit());
        final int cond = F91KeplerProtocol.owmToCondition(weatherSpec.getCurrentConditionCode());

        builder.write(F91KeplerConstants.UUID_CHAR_WEATHER_TEMP, F91KeplerProtocol.weatherTemperature(temp));
        builder.write(F91KeplerConstants.UUID_CHAR_WEATHER_CONDITION, F91KeplerProtocol.weatherCondition(cond));
    }

    private boolean useFahrenheit() {
        return "imperial".equals(GBApplication.getPrefs().getString("measurement_system", "metric"));
    }

    // --- Alarms -------------------------------------------------------------

    @Override
    public void onSetAlarms(final ArrayList<? extends Alarm> alarms) {
        if (has31()) {
            alarmSetGen++;
            // The alarm screen sends its list when it is left, and the ring itself
            // leaves it (the find-phone screen opens): that list still has the
            // ringing one-shot on, and outruns the read-back that would switch it off.
            final Set<Integer> ringing = switchOffRingingOneShots(alarms);
            transfers.queue("set alarm slots", F91KeplerTransfer.ALARMS, true,
                    builder -> addAlarmSlots(builder, alarms, ringing));
            return;
        }
        final List<? extends Alarm> list = new ArrayList<>(alarms);
        legacyAlarmHandler.post(() -> syncLegacyAlarm(list, true));
    }

    /** Runs the pre-3.1 alarm work on the main thread, one call at a time. */
    private final Handler legacyAlarmHandler = new Handler(Looper.getMainLooper());
    /** Marks the re-arm timer, so a new sync cancels it but not a queued save. */
    private static final Object LEGACY_TIMER = new Object();
    private static final long LEGACY_REARM_AFTER_MS = 90_000;
    /** Checks the wall clock this often: a delayed post does not count the time the phone sleeps. */
    private static final long LEGACY_CHECK_MAX_MS = 15 * 60_000;

    /**
     * Firmware before 3.1: the Alarm Service holds a single alarm, CHAR5
     * AlarmTime (absolute UTC epoch, 0 = disabled) + CHAR6 AlarmEnabled, and
     * switches it off as it rings. Arms the soonest next ring of all enabled
     * alarms (repeat days included), and again after each ring while connected
     * and on connect, so a repeating alarm keeps ringing. A one-shot the app
     * armed whose time has passed rang on the watch: it is switched off in the
     * app, not armed for the next day.
     *
     * @param alarms the app's alarms, or null to read them from the database
     * @param force  write even if the watch holds this ring already (the user
     *               saved the alarms). Otherwise the watch keeps what it has while
     *               the ring to arm is the one it holds, so switching the alarm
     *               off on the watch skips that ring instead of being undone at
     *               the next connect.
     */
    private void syncLegacyAlarm(@Nullable final List<? extends Alarm> alarms, final boolean force) {
        if (connectedFw != null && has31()) {
            return;   // queued before the version was known: the 3.1 path owns the alarms
        }
        legacyAlarmHandler.removeCallbacksAndMessages(LEGACY_TIMER);
        final List<? extends Alarm> list = alarms != null ? alarms : DBHelper.getAlarms(getDevice());
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final long nowMillis = System.currentTimeMillis();
        final long armedAt = prefs.getLong(F91KeplerConstants.PREF_LEGACY_ARMED_AT, 0L);
        final boolean passed = armedAt > 0 && armedAt * 1000L <= nowMillis;
        final int rangPos = passed ? prefs.getInt(F91KeplerConstants.PREF_LEGACY_ONCE_POS, -1) : -1;
        final int rangHm = prefs.getInt(F91KeplerConstants.PREF_LEGACY_ONCE_HM, -1);

        final Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMillis);
        Calendar soonest = null;
        Alarm armed = null;
        for (final Alarm alarm : list) {
            if (alarm == null || alarm.getUnused() || !alarm.getEnabled() || isRungOneShot(alarm, rangPos, rangHm)) {
                continue;
            }
            final Calendar next = F91KeplerProtocol.nextAlarm(now, alarm.getHour(), alarm.getMinute(),
                                                              alarm.getRepetition());
            if (soonest == null || next.before(soonest)) {
                soonest = next;
                armed = alarm;
            }
        }
        final long nextAt = soonest == null ? 0L : soonest.getTimeInMillis() / 1000L;
        if (!force && !passed && nextAt == armedAt) {
            // Same ring as armed (a new time zone or list would change it)
            LOG.debug("F91 alarm unchanged and not rung yet: the watch keeps what it has");
            if (armedAt > 0) {
                scheduleLegacyCheck(armedAt * 1000L + LEGACY_REARM_AFTER_MS);
            }
            return;
        }
        if (rangPos >= 0) {
            switchOffRungOneShot(rangPos, rangHm);
        }

        final SharedPreferences.Editor edit = prefs.edit()
                .remove(F91KeplerConstants.PREF_LEGACY_ONCE_POS)
                .remove(F91KeplerConstants.PREF_LEGACY_ONCE_HM);
        final Calendar ring = soonest;
        if (ring == null) {
            edit.putLong(F91KeplerConstants.PREF_LEGACY_ARMED_AT, 0L);
        } else {
            edit.putLong(F91KeplerConstants.PREF_LEGACY_ARMED_AT, ring.getTimeInMillis() / 1000L);
            if (armed.getRepetition() == 0) {
                edit.putInt(F91KeplerConstants.PREF_LEGACY_ONCE_POS, armed.getPosition())
                        .putInt(F91KeplerConstants.PREF_LEGACY_ONCE_HM, armed.getHour() * 60 + armed.getMinute());
            }
            // After it rang: off for a one-shot, the next ring for a repeating one
            scheduleLegacyCheck(ring.getTimeInMillis() + LEGACY_REARM_AFTER_MS);
        }
        // A sync of its own (on connect, after a ring) fails quietly like the other automatic ones
        transfers.queue("set alarms", F91KeplerTransfer.ALARMS, force, builder -> {
            if (ring == null) {
                builder.write(F91KeplerConstants.UUID_CHAR_ALARM_ENABLED, F91KeplerProtocol.alarmEnabled(false));
                builder.write(F91KeplerConstants.UUID_CHAR_ALARM_TIME, F91KeplerProtocol.alarmTime(0L));
            } else {
                // Write the time first, then enable: the firmware only arms when
                // AlarmEnabled && AlarmTime != 0. getTimeInMillis() is UTC, matching
                // the watch's UTC clock.
                final long epochSeconds = ring.getTimeInMillis() / 1000L;
                builder.write(F91KeplerConstants.UUID_CHAR_ALARM_TIME, F91KeplerProtocol.alarmTime(epochSeconds));
                builder.write(F91KeplerConstants.UUID_CHAR_ALARM_ENABLED, F91KeplerProtocol.alarmEnabled(true));
                LOG.debug("F91 alarm armed for {} (epoch {})", ring.getTime(), epochSeconds);
            }
            // Stored only once the watch took it: a dropped write is written again on connect
            builder.run(edit::apply);
        });
    }

    /**
     * Syncs again once {@code dueMillis} (wall clock) has passed, while the link
     * to a watch known to be pre-3.1 stays up (an alarm set in the first moment
     * of a 3.1 link also comes this way, before the version is known).
     */
    private void scheduleLegacyCheck(final long dueMillis) {
        final long wait = Math.max(1000L, Math.min(dueMillis - System.currentTimeMillis(), LEGACY_CHECK_MAX_MS));
        legacyAlarmHandler.postAtTime(() -> {
            if (!getDevice().isInitialized() || connectedFw == null || has31()) {
                return;
            }
            if (System.currentTimeMillis() >= dueMillis) {
                syncLegacyAlarm(null, false);
            } else {
                scheduleLegacyCheck(dueMillis);
            }
        }, LEGACY_TIMER, SystemClock.uptimeMillis() + wait);
    }

    /** Still the one-shot the app armed and the watch rang: same slot, no repeat days, same time. */
    private static boolean isRungOneShot(final Alarm alarm, final int pos, final int hm) {
        return pos >= 0 && alarm.getPosition() == pos && alarm.getRepetition() == 0
                && alarm.getHour() * 60 + alarm.getMinute() == hm;
    }

    /** How far the watch clock may run ahead of the phone's for {@link #switchOffRingingOneShots}. */
    private static final int RANG_SKEW_S = 10;

    /**
     * Firmware 3.1: the positions in {@code alarms} of the one-shots the watch
     * is ringing now ({@link F91KeplerProtocol#ringingOneShot}). They are
     * switched off in the app too, and the alarm screen reloads them. Only slots
     * the watch held when the alert came: one switched on since is not ringing.
     */
    private Set<Integer> switchOffRingingOneShots(final List<? extends Alarm> alarms) {
        final Set<Integer> ringing = new HashSet<>();
        final long rangAt = alarmRangAt;
        final long since = SystemClock.elapsedRealtime() - rangAt;
        final int rangHm = alarmRangHm;
        final int rangHmLate = alarmRangHmLate;
        if (rangAt == 0L || since >= RANG_WINDOW_MS) {
            return ringing;
        }
        for (final Alarm a : alarms) {
            if (a == null || !alarmRangSlots.contains(a.getPosition())) {
                continue;
            }
            if (F91KeplerProtocol.ringingOneShot(a.getEnabled(), a.getUnused(), a.getHour(),
                                                 a.getMinute(), a.getRepetition(), rangHm, since)
                    || F91KeplerProtocol.ringingOneShot(a.getEnabled(), a.getUnused(), a.getHour(),
                                                        a.getMinute(), a.getRepetition(), rangHmLate, since)) {
                ringing.add(a.getPosition());
            }
        }
        if (ringing.isEmpty()) {
            return ringing;
        }
        for (final nodomain.freeyourgadget.gadgetbridge.entities.Alarm a : DBHelper.getAlarms(getDevice())) {
            if (a.getEnabled() && ringing.contains(a.getPosition())) {
                LOG.info("F91 one-shot alarm {} is ringing on the watch, switching it off", a.getPosition());
                a.setEnabled(false);
                DBHelper.store(a);
            }
        }
        LocalBroadcastManager.getInstance(getContext())
                .sendBroadcast(new Intent(DeviceService.ACTION_SAVE_ALARMS));
        return ringing;
    }

    private static final long RANG_WINDOW_MS = 60_000L;

    private void switchOffRungOneShot(final int pos, final int hm) {
        for (final nodomain.freeyourgadget.gadgetbridge.entities.Alarm a : DBHelper.getAlarms(getDevice())) {
            if (a.getEnabled() && isRungOneShot(a, pos, hm)) {
                LOG.info("F91 one-shot alarm {} rang on the watch, switching it off", pos);
                a.setEnabled(false);
                DBHelper.store(a);
                LocalBroadcastManager.getInstance(getContext())
                        .sendBroadcast(new Intent(DeviceService.ACTION_SAVE_ALARMS));
            }
        }
    }

    /**
     * Firmware 3.1: the five Record ALARM slots, by Gadgetbridge alarm position.
     * Every slot is written -- an absent or unused alarm as disabled -- so a slot
     * removed on the phone cannot keep ringing on the watch. The legacy one-shot
     * alarm (B2F5/B2F6) is switched off in the same breath: an alarm set by an
     * older Gadgetbridge would otherwise ring alongside the slots.
     */
    private void addAlarmSlots(final TransactionBuilder builder, final List<? extends Alarm> alarms) {
        addAlarmSlots(builder, alarms, java.util.Collections.emptySet());
    }

    private F91KeplerAlarmsOnWatch alarmsOnWatch() {
        return new F91KeplerAlarmsOnWatch(
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()));
    }

    /** {@code forceOff}: positions written off whatever the list says. */
    private void addAlarmSlots(final TransactionBuilder builder, final List<? extends Alarm> alarms,
                               final Set<Integer> forceOff) {
        final Alarm[] bySlot = new Alarm[F91KeplerConstants.ALARM_SLOTS_31];
        for (final Alarm a : alarms) {
            if (a != null && a.getPosition() >= 0 && a.getPosition() < bySlot.length) {
                bySlot[a.getPosition()] = a;
            }
        }
        final F91KeplerAlarmsOnWatch onWatch = alarmsOnWatch();
        final BluetoothGattCharacteristic record = getCharacteristic(F91KeplerConstants.UUID_CHAR_RECORD);
        for (int i = 0; i < bySlot.length; i++) {
            final int index = i;
            final Alarm a = bySlot[i];
            final boolean on = a != null && a.getEnabled() && !a.getUnused() && !forceOff.contains(i);
            final byte[] slot = a == null
                    ? F91KeplerProtocol.alarmSlot(false, 0, 0, 0)
                    : F91KeplerProtocol.alarmSlot(on, a.getHour(), a.getMinute(), a.getRepetition());
            builder.write(record, F91KeplerProtocol.record(F91KeplerConstants.REC_ALARM, i, slot));
            // Runs only once the watch took the write above: a refused write or
            // a dropped link ends the transaction before it. Without the
            // characteristic there is no write to wait for.
            if (record != null) {
                builder.run(() -> onWatch.accepted(index, slot));
            }
        }
        builder.write(F91KeplerConstants.UUID_CHAR_ALARM_ENABLED, F91KeplerProtocol.alarmEnabled(false));
        builder.write(F91KeplerConstants.UUID_CHAR_ALARM_TIME, F91KeplerProtocol.alarmTime(0L));
    }

    /**
     * Select and read the five ALARM records (select = {@code [type][index]}
     * with no payload). The answers arrive in {@link #onAlarmSlotRead}, in
     * order. {@code thenWrite}: write the app's slots once all five are in (the
     * connect path); otherwise only reconcile (after the watch rang one).
     * {@code afterRing}: started by an alarm alert, see {@link #finishAlarmRead}.
     */
    void readAlarmSlots(final boolean thenWrite, final boolean afterRing) {
        java.util.Arrays.fill(alarmReadSlots, null);
        alarmReadWrite = thenWrite;
        alarmReadAfterRing = afterRing;
        alarmReadGen = alarmSetGen;
        final TransactionBuilder builder = createTransactionBuilder("read alarm slots");
        // Transactions run one at a time: a sound read still "on the air" here was
        // dropped without a callback (Android refused it locally). Its change waits.
        builder.run(() -> {
            endPendingReads();
            if (soundInFlight) {
                endSoundRead();
                onSoundCfgRead(null);
            }
            if (alarmSoundInFlight) {
                onAlarmSoundRead(null);
            }
            chimeToneInFlight = false;
        });
        for (int i = 0; i < F91KeplerConstants.ALARM_SLOTS_31; i++) {
            builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                          F91KeplerProtocol.record(F91KeplerConstants.REC_ALARM, i, new byte[0]));
            builder.read(F91KeplerConstants.UUID_CHAR_RECORD);
        }
        builder.queue();
    }

    /**
     * One ALARM record answer. A failed or unparseable read ends the round:
     * the slots are written from the app's list exactly as before this
     * read-back existed, so a watch that cannot answer loses nothing.
     */
    private void onAlarmSlotRead(final byte[] value) {
        final int[] slot = F91KeplerProtocol.alarmRecord(value);
        if (slot == null || slot[0] >= alarmReadSlots.length) {
            LOG.warn("F91 alarm slot read failed, writing the app's alarms as they are");
            finishAlarmRead(false);
            return;
        }
        alarmReadSlots[slot[0]] = slot;
        if (slot[0] == alarmReadSlots.length - 1) {
            finishAlarmRead(true);
        }
    }

    private void finishAlarmRead(final boolean complete) {
        final boolean write = alarmReadWrite;
        final boolean raced = alarmReadGen != alarmSetGen;
        alarmReadGen = -1;
        // A sound switch changed during the read-back waited for the select register.
        if (!soundWriteKeys.isEmpty() && !soundReadDue()) {
            readSoundCfg();
        }
        final SharedPreferences soundPrefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (has32() && (soundPrefs.getBoolean(F91KeplerConstants.PREF_SOUND_SNOOZE_DIRTY, false)
                || (F91KeplerFirmware.hasToneChoice(connectedFw)
                    && soundPrefs.getBoolean(F91KeplerConstants.PREF_SOUND_ALARM_TONE_DIRTY, false)))) {
            readAlarmSounds();
        }
        final boolean afterRing = alarmReadAfterRing;
        alarmReadAfterRing = false;
        if (raced) {
            // onSetAlarms has written the user's list already. After a ring that
            // list may be the alarm screen's, left as the ring opened the find-phone
            // screen, with the rung one-shot still on: it is switched off and the
            // list written again (a one-shot rung on the watch is never an edit).
            // Only at the minute that rang: a slot read off at another time may be
            // one the user has just switched on again.
            if (afterRing && complete && reconcileOneShots(alarmRangHm, alarmRangHmLate) > 0) {
                transfers.queue("restore alarm slots", F91KeplerTransfer.ALARMS, false,
                        builder -> addAlarmSlots(builder, DBHelper.getAlarms(getDevice())));
            } else {
                LOG.debug("F91 alarms were edited during the read-back, keeping the edit");
            }
            return;
        }
        if (complete) {
            reconcileOneShots(-1, -1);
        }
        if (write) {
            transfers.queue("restore alarm slots", F91KeplerTransfer.ALARMS, false,
                    builder -> addAlarmSlots(builder, DBHelper.getAlarms(getDevice())));
        }
    }

    /**
     * One-shots the watch has rung are switched off in the app too; how many.
     * One switched on in the app but not sent yet looks the same on the watch:
     * it is left on ({@link F91KeplerAlarmsOnWatch}).
     * {@code hm}, {@code hmLate}: only alarms set to one of these minutes, or
     * any when both are -1.
     */
    private int reconcileOneShots(final int hm, final int hmLate) {
        int changed = 0;
        final F91KeplerAlarmsOnWatch onWatch = alarmsOnWatch();
        for (final nodomain.freeyourgadget.gadgetbridge.entities.Alarm a : DBHelper.getAlarms(getDevice())) {
            final int pos = a.getPosition();
            final int aHm = a.getHour() * 60 + a.getMinute();
            if (pos < 0 || pos >= alarmReadSlots.length
                    || ((hm >= 0 || hmLate >= 0) && aHm != hm && aHm != hmLate)) {
                continue;
            }
            if (F91KeplerProtocol.watchRangOneShot(a.getEnabled(), a.getUnused(), a.getHour(),
                                                   a.getMinute(), a.getRepetition(),
                                                   alarmReadSlots[pos])
                    && onWatch.holds(a)) {
                LOG.info("F91 one-shot alarm {} rang on the watch, switching it off", pos);
                a.setEnabled(false);
                DBHelper.store(a);
                changed++;
            }
        }
        if (changed > 0) {
            LocalBroadcastManager.getInstance(getContext())
                    .sendBroadcast(new Intent(DeviceService.ACTION_SAVE_ALARMS));
        }
        return changed;
    }

    // --- Firmware 3.1: options, counters, forecast, sun --------------------

    /** UiOptions (F2F3) from the four 3.1 preferences. */
    private void addUiOptions(final TransactionBuilder builder) {
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final int bits = F91KeplerProtocol.uiOptionBits(
                prefs.getBoolean(F91KeplerConstants.PREF_WEEKDAY, false),
                prefs.getString(F91KeplerConstants.PREF_WEEKDAY_LANG, "auto"),
                Locale.getDefault(),
                prefs.getBoolean(F91KeplerConstants.PREF_QUIET_TEXT, false),
                prefs.getBoolean(F91KeplerConstants.PREF_HOURLY_CHIME, false))
                // only 3.3.2 knows the bit: an older watch refuses the whole write
                | (secondZoneWanted() ? F91KeplerConstants.UIOPT_SECOND_ZONE : 0)
                // only 3.3.6 knows bit 5, same reason
                | F91KeplerProtocol.dateLayoutBit(connectedFw,
                        prefs.getString(F91KeplerConstants.PREF_DATE_LAYOUT, F91KeplerConstants.DATE_LAYOUT_NOW));
        builder.write(F91KeplerConstants.UUID_CHAR_UI_OPTIONS, F91KeplerProtocol.uiOptions(bits));
    }

    /**
     * The second time zone record (firmware 3.3.2), or null when it is off,
     * not picked, the watch is older, or the zone is outside what it takes.
     */
    @Nullable
    private byte[] secondZonePayload() {
        if (!secondZoneWanted()) {
            return null;
        }
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final String id = prefs.getString(F91KeplerConstants.PREF_SECOND_ZONE_ID, "");
        return F91KeplerZone.payload(TimeZone.getTimeZone(id), System.currentTimeMillis(),
                F91KeplerZone.name(prefs.getString(F91KeplerConstants.PREF_SECOND_ZONE_NAME, ""), id));
    }

    /**
     * Switched on with a zone picked, on a 3.3.2 watch. Every real zone fits the
     * watch's range, so the face bit follows this (a zone the watch refused
     * leaves it showing seconds).
     */
    private boolean secondZoneWanted() {
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        return F91KeplerFirmware.hasSecondZone(connectedFw)
                && prefs.getBoolean(F91KeplerConstants.PREF_SECOND_ZONE, false)
                && !prefs.getString(F91KeplerConstants.PREF_SECOND_ZONE_ID, "").isEmpty();
    }

    /**
     * The zone first, then UiOptions with its bit: the watch keeps the zone in
     * RAM only, so this goes out on every connect and on every change. Its own
     * transfer, so a refused zone cannot cancel the other 3.1 restores.
     */
    private void queueSecondZone(final boolean byUser) {
        final byte[] zone = secondZonePayload();
        transfers.queue("set second zone", F91KeplerTransfer.SETTINGS, byUser, builder -> {
            if (zone != null) {
                builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                              F91KeplerProtocol.record(F91KeplerConstants.REC_ZONE, 0, zone));
            }
            addUiOptions(builder);
        });
    }

    /** All three counter names; the counts stay the watch's (see counterName). */
    private void addCounterNames(final TransactionBuilder builder) {
        for (int i = 0; i < F91KeplerConstants.COUNTERS; i++) {
            addCounterName(builder, i);
        }
    }

    private void addCounterName(final TransactionBuilder builder, final int index) {
        final String name = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress())
                .getString(F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + index, "");
        builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                      F91KeplerProtocol.record(F91KeplerConstants.REC_COUNTER, index,
                                               F91KeplerProtocol.counterName(name)));
    }

    /**
     * The 7-day forecast and today's sunrise/sunset (Record FORECAST, SUN). Both
     * are RAM-only on the watch, so they ride along with every weather push and
     * every 3.1 connect. Day 0 is today (GB keeps today apart from its forecast
     * list, which starts tomorrow). Days GB has no forecast for are not sent: the
     * watch shows "--" for them. No-op without weather.
     */
    private void addForecastAndSun(final TransactionBuilder builder) {
        final WeatherSpec w = Weather.getWeatherSpec();
        if (w == null) {
            return;
        }
        final boolean f = useFahrenheit();
        builder.write(F91KeplerConstants.UUID_CHAR_RECORD, F91KeplerProtocol.record(
                F91KeplerConstants.REC_FORECAST, 0, F91KeplerProtocol.forecastDay(
                        F91KeplerProtocol.owmToCondition(w.getCurrentConditionCode()),
                        F91KeplerProtocol.tempInUnit(w.getTodayMaxTemp(), f),
                        F91KeplerProtocol.tempInUnit(w.getTodayMinTemp(), f))));
        final List<WeatherSpec.Daily> days = w.getForecasts();
        for (int d = 1; d < F91KeplerConstants.FORECAST_DAYS && d - 1 < days.size(); d++) {
            final WeatherSpec.Daily day = days.get(d - 1);
            builder.write(F91KeplerConstants.UUID_CHAR_RECORD, F91KeplerProtocol.record(
                    F91KeplerConstants.REC_FORECAST, d, F91KeplerProtocol.forecastDay(
                            F91KeplerProtocol.owmToCondition(day.getConditionCode()),
                            F91KeplerProtocol.tempInUnit(day.getMaxTemp(), f),
                            F91KeplerProtocol.tempInUnit(day.getMinTemp(), f))));
        }
        final TimeZone tz = TimeZone.getDefault();
        final Calendar today = Calendar.getInstance(tz);
        builder.write(F91KeplerConstants.UUID_CHAR_RECORD, F91KeplerProtocol.record(
                F91KeplerConstants.REC_SUN, 0, F91KeplerProtocol.sunTimes(
                        F91KeplerProtocol.sunMinute(w.getSunRise(), today, tz),
                        F91KeplerProtocol.sunMinute(w.getSunSet(), today, tz))));
    }

    // --- Device control -----------------------------------------------------

    @Override
    public void onFindDevice(final boolean start) {
        final TransactionBuilder builder = createTransactionBuilder("find device");
        // rev-A has no buzzer; the loudest "find" signal is a full-screen
        // alert that blinks the panel on/off. The firmware starts it (FIND_ON)
        // / stops it (FIND_OFF); any watch button also dismisses it.
        builder.write(F91KeplerConstants.UUID_CHAR_DEVICE_COMMAND,
                start ? F91KeplerConstants.CMD_FIND_ON : F91KeplerConstants.CMD_FIND_OFF);
        builder.queue();
    }

    @Override
    public void onReboot() {
        // Debug screen "Reboot" and the settings' "Restart watch": 0x01, a deferred reset.
        final TransactionBuilder builder = createTransactionBuilder("reset");
        builder.write(F91KeplerConstants.UUID_CHAR_DEVICE_COMMAND, F91KeplerConstants.CMD_RESET);
        builder.queue();
    }

    @Override
    public void onFactoryReset() {
        // Debug screen "Factory reset" and the settings' "Clear pairings" (after a
        // confirm): 0x16 erases every bond on the watch and reboots. After it the
        // phone still holds its side of the bond and must forget the watch in
        // Android's Bluetooth settings before pairing again; the confirm says so.
        final TransactionBuilder builder = createTransactionBuilder("factory reset");
        builder.write(F91KeplerConstants.UUID_CHAR_DEVICE_COMMAND, F91KeplerConstants.CMD_CLEAR_BONDS);
        builder.queue();
    }

    // --- Image (Image mode) -------------------------------------------------

    /**
     * Ask the watch what image it holds, but only when we have one to compare
     * against. The answer arrives in {@link #onCharacteristicRead}.
     */
    private void addImageCheck(final TransactionBuilder builder) {
        imageAttempts = 0;
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (prefs.getBoolean(F91KeplerConstants.PREF_IMAGE_GAVE_UP, false)
                || F91KeplerImageStore.load(getDevice()) == null) {
            return;
        }
        // Pending from now (a Send during the connect writes must not start a second
        // upload), and over after the read even when the watch has no such
        // characteristic (no read is added). A refused write before it, which skips
        // the rest of the transaction, clears it in onCharacteristicWrite.
        imageCheckPending = true;
        builder.read(F91KeplerConstants.UUID_CHAR_IMAGE_CONTROL);
        builder.run(() -> imageCheckPending = false);
    }

    /**
     * Decide what to do about the stored image: a matching checksum means the
     * watch already has it, anything else means upload. Passing {@code null}
     * states "the watch does not have it" without asking.
     *
     * <p>Every image decision funnels through here, and each call spends at most
     * one upload, so the round is bounded to the first try plus one retry before
     * the user is told. Nothing here trusts a local flag: the watch either
     * confirms the checksum or it does not.
     */
    private void reconcileImage(final byte[] control) {
        imageCheckPending = false;
        final byte[] frame = F91KeplerImageStore.load(getDevice());
        if (frame == null) {
            imageAttempts = 0;
            return;
        }
        if (F91KeplerProtocol.imageControlMatches(control, F91KeplerImageCodec.xor8(frame))) {
            if (imageAttempts > 0) {
                // The read that trails an upload: the watch latched what we sent.
                LOG.debug("F91 image upload confirmed by the watch (attempt {})", imageAttempts);
            } else {
                LOG.debug("F91 watch already holds the stored image, skipping the upload");
            }
            imageAttempts = 0;
            // Also when it was already there: a screen waiting for the watch learns it is done.
            transfers.finish(F91KeplerTransfer.IMAGE, true);
            return;
        }
        if (imageAttempts >= IMAGE_MAX_ATTEMPTS) {
            LOG.warn("F91 image not confirmed after {} upload attempts, giving up", imageAttempts);
            imageAttempts = 0;
            GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                    .putBoolean(F91KeplerConstants.PREF_IMAGE_GAVE_UP, true).apply();
            transfers.finish(F91KeplerTransfer.IMAGE, false);
            return;
        }
        imageAttempts++;
        LOG.debug("F91 uploading the stored image (attempt {})", imageAttempts);
        sendImage(frame);
    }

    /**
     * Upload one frame: begin, the 26 chunks, then commit with the checksum. The
     * writes are write-with-response and the queue preserves their order, so the
     * firmware sees a complete buffer before it latches.
     *
     * <p>Two things can then happen, and both come back to
     * {@link #reconcileImage}. If every write is accepted, the trailing read
     * reports the checksum the watch actually latched. If a write is rejected --
     * which is exactly what the firmware does to a commit whose checksum does not
     * match its buffer -- the queue abandons the rest of this transaction,
     * including that read, so {@link #onCharacteristicWrite} reports the failure
     * instead.
     */
    private void sendImage(final byte[] frame) {
        if (getCharacteristic(F91KeplerConstants.UUID_CHAR_IMAGE_CHUNK) == null) {
            // Firmware without Image mode: the writes would be dropped and nothing would answer.
            LOG.warn("F91 watch has no image characteristic, not uploading");
            transfers.finish(F91KeplerTransfer.IMAGE, false);
            return;
        }
        transfers.queue("send image", F91KeplerTransfer.IMAGE, true, builder -> {
            builder.write(F91KeplerConstants.UUID_CHAR_IMAGE_CONTROL, F91KeplerProtocol.imageBegin());
            for (final byte[] chunk : F91KeplerProtocol.imageChunks(frame)) {
                builder.write(F91KeplerConstants.UUID_CHAR_IMAGE_CHUNK, chunk);
            }
            builder.write(F91KeplerConstants.UUID_CHAR_IMAGE_CONTROL,
                          F91KeplerProtocol.imageCommit(F91KeplerImageCodec.xor8(frame)));
            builder.read(F91KeplerConstants.UUID_CHAR_IMAGE_CONTROL);
        });
    }

    // --- Live picture ---------------------------------------------------------

    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    /** Calendar queries (and later network) stay off the main thread; the send is posted back. */
    private final ExecutorService liveExecutor = Executors.newSingleThreadExecutor();
    private final Runnable liveTick = () -> refreshLive(false, false);
    private volatile boolean liveDisposed;
    /** Storing a read list and forgetting it on dispose never interleave. */
    private final Object lapsPrefLock = new Object();

    /**
     * Draw the chosen live picture and send it like an uploaded photo. On
     * connect and every {@link F91KeplerConstants#LIVE_INTERVAL_MS} while
     * connected ({@code force} false: only when due); Send now and a new
     * choice force it, also while the watch is away (the next connect sends it).
     * {@code tell}: a problem is also shown as a toast (Send now).
     */
    private void refreshLive(final boolean force, final boolean tell) {
        liveHandler.removeCallbacks(liveTick);
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final F91KeplerLivePicture.Preset preset = F91KeplerLive.preset(prefs);
        if (preset == F91KeplerLivePicture.Preset.OFF || liveDisposed) {
            return;
        }
        if (!force) {
            if (!getDevice().isInitialized()
                    || getCharacteristic(F91KeplerConstants.UUID_CHAR_IMAGE_CHUNK) == null) {
                return;
            }
            final long since = System.currentTimeMillis()
                    - prefs.getLong(F91KeplerConstants.PREF_LIVE_LAST_SENT, 0);
            final long every = F91KeplerLive.interval(prefs);
            if (since >= 0 && since < every) {
                liveHandler.postDelayed(liveTick, every - since);
                return;
            }
        }
        final boolean use24h = is24HourMode();
        try {
            liveExecutor.execute(() -> makeLive(preset, use24h, force, tell));
        } catch (final java.util.concurrent.RejectedExecutionException e) {
            LOG.debug("F91 live picture: support already closed");
        }
    }

    /** On the live executor: draw the card, then hand it to the main thread. */
    private void makeLive(final F91KeplerLivePicture.Preset preset, final boolean use24h,
                          final boolean force, final boolean tell) {
        byte[] frame = null;
        String problem = null;
        try {
            frame = F91KeplerLive.make(getContext(),
                    GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()), preset, use24h).pack();
        } catch (final F91KeplerLive.Failure f) {
            problem = f.getMessage();
        } catch (final RuntimeException e) {
            LOG.warn("F91 live picture failed", e);
        }
        final byte[] made = frame;
        final String why = problem;
        liveHandler.post(() -> deliverLive(preset, made, why, force, tell));
    }

    /**
     * On the main thread, where onSendConfiguration also runs, so a switch to Off
     * in the meantime is seen: store and send the card, or record the problem.
     */
    private void deliverLive(final F91KeplerLivePicture.Preset preset, @Nullable final byte[] frame,
                             @Nullable final String problem, final boolean force, final boolean tell) {
        if (liveDisposed) {
            return;
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (F91KeplerLive.preset(prefs) != preset) {
            return;                     // the choice changed while drawing; its own refresh runs
        }
        try {
            if (problem != null) {
                LOG.warn("F91 live picture: {}", problem);
                final SharedPreferences.Editor edit = prefs.edit().putString(F91KeplerConstants.PREF_LIVE_STATUS, problem);
                if (preset == F91KeplerLivePicture.Preset.CRYPTO || preset == F91KeplerLivePicture.Preset.STOCK) {
                    // A price service counts the failed call too: no new try on every
                    // reconnect, only after the interval (as the iPhone app waits).
                    edit.putLong(F91KeplerConstants.PREF_LIVE_LAST_SENT, System.currentTimeMillis());
                }
                edit.apply();
                if (tell) {
                    GB.toast(getContext(), problem, Toast.LENGTH_LONG, GB.WARN);
                }
                return;
            }
            if (frame == null) {
                return;
            }
            if (!force && Arrays.equals(frame, F91KeplerImageStore.load(getDevice()))) {
                // Same card as before: the connect check has already put it on the watch.
                LOG.debug("F91 live picture unchanged, not re-sending");
                markLiveSent(prefs);
                return;
            }
            F91KeplerImageStore.save(getDevice(), frame);
            prefs.edit().putString(F91KeplerConstants.PREF_LIVE_FRAME, F91KeplerLive.hex(frame)).apply();
            markLiveSent(prefs);
            LOG.info("F91 live picture made ({})", preset.value);
            sendStoredImage();
        } catch (final IOException e) {
            LOG.warn("F91 live picture could not be stored", e);
        } finally {
            if (getDevice().isInitialized()) {
                liveHandler.removeCallbacks(liveTick);
                liveHandler.postDelayed(liveTick, F91KeplerLive.interval(prefs));
            }
        }
    }

    /** Stamped only once the card is stored, so a failed save is retried on the next tick. */
    private static void markLiveSent(final SharedPreferences prefs) {
        prefs.edit().putLong(F91KeplerConstants.PREF_LIVE_LAST_SENT, System.currentTimeMillis())
                .putString(F91KeplerConstants.PREF_LIVE_STATUS, "").apply();
    }

    /** Off removes the last card (a stale one) unless a photo replaced it meanwhile. */
    private void onLivePresetChanged() {
        if (!dropLiveFrameIfOff()) {
            // No toast: picking Calendar may be asking for its permission right now.
            refreshLive(true, false);
        }
    }

    /** With the live picture off: forget its last card. Returns whether it is off. */
    private boolean dropLiveFrameIfOff() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (F91KeplerLive.preset(prefs) != F91KeplerLivePicture.Preset.OFF) {
            return false;
        }
        liveHandler.removeCallbacks(liveTick);
        if (prefs.contains(F91KeplerConstants.PREF_LIVE_FRAME)) {
            if (F91KeplerLive.isLastLiveFrame(prefs, F91KeplerImageStore.load(getDevice()))) {
                F91KeplerImageStore.delete(getDevice());
            }
            prefs.edit().remove(F91KeplerConstants.PREF_LIVE_FRAME)
                    .remove(F91KeplerConstants.PREF_LIVE_STATUS).apply();
        }
        return true;
    }

    // --- Settings -----------------------------------------------------------

    @Override
    public void onSendConfiguration(final String config) {
        super.onSendConfiguration(config);
        if (config != null && config.startsWith("f91_voice_")) {
            VoiceLink link = voice;
            if (link != null) link.configure(config);
            return;
        }
        switch (config) {
            case DeviceSettingsPreferenceConst.PREF_TIMEFORMAT:
                transfers.queue("set time mode", F91KeplerTransfer.SETTINGS, true, this::addTimeMode);
                break;
            case F91KeplerModes.PREF_MODES:
            case F91KeplerModes.PREF_MODES_31: {
                // Not for OK without a change, nor for the list this firmware does not use.
                if (!config.equals(F91KeplerModes.key(has31())) || !modesEdited()) {
                    break;
                }
                transfers.queue("set mode order", F91KeplerTransfer.SETTINGS, true, builder -> addModeOrder(builder));
                warnIfModesDropped();
                break;
            }
            case F91KeplerConstants.PREF_SECOND_ZONE:
            case F91KeplerConstants.PREF_SECOND_ZONE_ID:
            case F91KeplerConstants.PREF_SECOND_ZONE_NAME: {
                if (F91KeplerFirmware.hasSecondZone(connectedFw)) {
                    queueSecondZone(true);
                }
                break;
            }
            case F91KeplerConstants.PREF_WEEKDAY:
            case F91KeplerConstants.PREF_WEEKDAY_LANG:
            case F91KeplerConstants.PREF_DATE_LAYOUT:
            case F91KeplerConstants.PREF_QUIET_TEXT:
            case F91KeplerConstants.PREF_HOURLY_CHIME: {
                // Away or pre-3.1: nothing to do now -- the next 3.1 connect
                // re-pushes every option (restorePhoneOwnedConfig).
                if (has31()) {
                    transfers.queue("set ui options", F91KeplerTransfer.SETTINGS, true, builder -> addUiOptions(builder));
                }
                break;
            }
            case F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + "0":
            case F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + "1":
            case F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + "2": {
                if (has31()) {
                    transfers.queue("set counter name", F91KeplerTransfer.SETTINGS, true,
                            builder -> addCounterName(builder, config.charAt(config.length() - 1) - '0'));
                    // An empty name resets the count on the watch: show what it holds now.
                    final TransactionBuilder counters = createTransactionBuilder("read counters");
                    addCounterReads(counters);
                    counters.queue();
                }
                break;
            }
            case F91KeplerConstants.PREF_BRIGHTNESS: {
                if (!getDevice().isInitialized()) {
                    // Nothing to write to: remember it and let the connect-time
                    // restores push it on the next connect, once the firmware is
                    // known to have F2F2. Without this the change was silently lost.
                    GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress())
                            .edit().putBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, true).apply();
                    break;
                }
                // Dirty until the watch took it: a failed write is then sent by Try
                // again or the next connect, like a change made while away.
                final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
                prefs.edit().putBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, true).apply();
                transfers.queue("set brightness", F91KeplerTransfer.SETTINGS, true, builder -> {
                    addBrightness(builder);
                    builder.run(() -> prefs.edit().putBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, false).apply());
                });
                break;
            }
            case F91KeplerConstants.PREF_SLEEP_ENABLED:
            case F91KeplerConstants.PREF_SLEEP_START:
            case F91KeplerConstants.PREF_SLEEP_END: {
                transfers.queue("set sleep window", F91KeplerTransfer.SETTINGS, true, builder -> addRadioSchedule(builder));
                break;
            }
            case F91KeplerConstants.PREF_SOUND_LOST:
                if (getDevice().isInitialized() && !F91KeplerFirmware.hasLostAlert(connectedFw)) {
                    break;                  // 3.2.1 could beep falsely after a radio-off night
                }
                // fall through
            case F91KeplerConstants.PREF_SOUND_MUTE:
            case F91KeplerConstants.PREF_SOUND_CALL:
            case F91KeplerConstants.PREF_SOUND_TEXT:
            case F91KeplerConstants.PREF_SOUND_LOWBATT: {
                // connectedFw outlives a disconnect (it is cleared in initializeDevice),
                // so a pending auto-reconnect must not count as connected.
                if (getDevice().isInitialized() && has32()) {
                    // Read first: silent mode may have been switched on the watch, or
                    // quiet hours in the companion app, since this connect.
                    soundWriteKeys.add(config);
                    // An alarm read-back holds the select register: finishAlarmRead reads then.
                    if (alarmReadGen < 0) {
                        readSoundCfg();
                    }
                } else {
                    // Away (or not read yet): the next 3.2 connect reads the watch, then writes this.
                    addSoundDirty(GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()),
                                  java.util.Collections.singletonList(config));
                }
                break;
            }
            case F91KeplerConstants.PREF_SOUND_SNOOZE: {
                // Away, reconnecting, or an alarm read-back holds the select register:
                // finishAlarmRead / the next connect reads and writes it.
                markSnoozeDirty();
                if (getDevice().isInitialized() && has32() && alarmReadGen < 0) {
                    readAlarmSounds();
                }
                break;
            }
            case F91KeplerConstants.PREF_SOUND_ALARM_TONE: {
                // Like the snooze: read the five alarms, then write each with the new tone.
                final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
                prefs.edit().putBoolean(F91KeplerConstants.PREF_SOUND_ALARM_TONE_DIRTY, true).apply();
                if (getDevice().isInitialized() && F91KeplerFirmware.hasToneChoice(connectedFw)) {
                    if (alarmReadGen < 0) {
                        readAlarmSounds();
                    }
                    previewTone(toneSetting(prefs, config, F91KeplerConstants.TONE_ALARM_DEFAULT));
                }
                break;
            }
            case F91KeplerConstants.PREF_SOUND_CHIME_TONE: {
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                        .putBoolean(F91KeplerConstants.PREF_SOUND_CHIME_TONE_DIRTY, true).apply();
                if (getDevice().isInitialized() && F91KeplerFirmware.hasToneChoice(connectedFw)) {
                    writeChimeTone(true);
                }
                break;
            }
            case F91KeplerConstants.PREF_SOUND_TEST: {
                if (getDevice().isInitialized() && has32()) {
                    final TransactionBuilder builder = createTransactionBuilder("test sound");
                    builder.write(F91KeplerConstants.UUID_CHAR_RECORD,
                                  F91KeplerProtocol.soundPlay(F91KeplerConstants.TONE_BEEP));
                    builder.queue();
                }
                break;
            }
            case F91KeplerConstants.PREF_LIGHT_UP: {
                final TransactionBuilder builder = createTransactionBuilder("light up");
                builder.write(F91KeplerConstants.UUID_CHAR_DEVICE_COMMAND, F91KeplerConstants.CMD_DISPLAY_ON);
                builder.queue();
                break;
            }
            case F91KeplerConstants.PREF_RESTART:
                onReboot();
                break;
            case F91KeplerConstants.PREF_CLEAR_PAIRINGS:
                onFactoryReset();
                break;
            case F91KeplerConstants.PREF_IMAGE_UPLOAD:
                sendStoredImage();
                break;
            case F91KeplerConstants.PREF_LIVE_PRESET:
                onLivePresetChanged();
                break;
            case F91KeplerConstants.PREF_LIVE_SEND:
                refreshLive(true, true);
                break;
            case F91KeplerConstants.PREF_LIVE_COIN:
            case F91KeplerConstants.PREF_LIVE_STOCK_SERVICE:
            case F91KeplerConstants.PREF_LIVE_STOCK_SYMBOL:
            case F91KeplerConstants.PREF_LIVE_STOCK_KEY:
                refreshLive(true, false);       // the new coin or symbol right away
                break;
            default:
                if (config.startsWith(F91KeplerConstants.PREF_TRANSFER_RETRY_PREFIX)) {
                    retryTransfer(config.substring(F91KeplerConstants.PREF_TRANSFER_RETRY_PREFIX.length()));
                }
                break;
        }
    }

    /**
     * The activity has already stored the packed frame; this is "send it now",
     * and the first of the two attempts. Also Try again after a failed upload.
     */
    private void sendStoredImage() {
        final byte[] frame = F91KeplerImageStore.load(getDevice());
        if (frame == null) {
            LOG.warn("F91 image upload requested but no frame is stored");
            return;
        }
        // An explicit send is also the way out of a given-up round.
        GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                .putBoolean(F91KeplerConstants.PREF_IMAGE_GAVE_UP, false).apply();
        if (!getDevice().isInitialized()) {
            // The connect check sends the stored frame.
            transfers.waiting(F91KeplerTransfer.IMAGE);
            return;
        }
        if (transfers.isRunning(F91KeplerTransfer.IMAGE) || imageCheckPending) {
            // Its trailing read (or the connect check's) compares against the newest
            // stored frame, and a mismatch spends an upload on it.
            LOG.debug("F91 image upload already running, not starting a second one");
            return;
        }
        imageAttempts = 1;
        sendImage(frame);
    }

    /**
     * Try again, from a failed transfer's notification: send that kind anew from
     * what the app holds now (not a replay of the old writes, which may be stale).
     */
    private void retryTransfer(final String kindName) {
        final F91KeplerTransfer kind;
        try {
            kind = F91KeplerTransfer.valueOf(kindName);
        } catch (final IllegalArgumentException e) {
            LOG.warn("F91 retry for an unknown transfer {}", kindName);
            return;
        }
        if (!getDevice().isInitialized()) {
            return;
        }
        LOG.info("F91 trying the {} transfer again", kind);
        switch (kind) {
            case IMAGE:
                sendStoredImage();
                break;
            case ALARMS:
                onSetAlarms(new ArrayList<>(DBHelper.getAlarms(getDevice())));
                break;
            case SOUNDS:
                if (has32()) {
                    // Every switch as the app shows it, into a fresh read of the watch's
                    // record (read-modify-write as for a single change), and the snooze.
                    soundWriteKeys.addAll(java.util.Arrays.asList(
                            F91KeplerConstants.PREF_SOUND_MUTE, F91KeplerConstants.PREF_SOUND_CALL,
                            F91KeplerConstants.PREF_SOUND_TEXT, F91KeplerConstants.PREF_SOUND_LOWBATT,
                            F91KeplerConstants.PREF_SOUND_LOST));
                    markSnoozeDirty();
                    // A tone is resent only if its own change is still pending (its flag is
                    // kept until the watch took it); forcing it here would overwrite tones
                    // the companion app set per alarm or as a melody.
                    if (alarmReadGen < 0) {
                        readSoundCfg();
                        readAlarmSounds();
                    }
                }
                break;
            case SETTINGS:
                final boolean hasModeOrder =
                        F91KeplerFirmware.atLeast(connectedFw, F91KeplerFirmware.MIN_MODE_ORDER_10);
                final boolean modesEdited = modesEdited();
                transfers.queue("set settings again", F91KeplerTransfer.SETTINGS, true, builder -> {
                    addTimeMode(builder);
                    addDst(builder);
                    addRadioSchedule(builder);
                    if (hasModeOrder && modesEdited) {
                        addModeOrder(builder);
                    }
                    // Only a brightness change that did not get through: SW3 on the
                    // Flashlight screen sets it on the watch, so it is never pushed blindly.
                    final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
                    if (prefs.getBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, false)
                            && F91KeplerFirmware.atLeast(connectedFw, F91KeplerFirmware.MIN_BRIGHTNESS)) {
                        addBrightness(builder);
                        builder.run(() -> prefs.edit().putBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, false).apply());
                    }
                    if (has31()) {
                        addUiOptions(builder);
                        addCounterNames(builder);
                    }
                });
                if (hasModeOrder && !modesEdited) {
                    readModeOrder();
                }
                break;
            case WEATHER:
                sendWeather(true);
                break;
            case NOTIFICATIONS:
                transfers.queue("notifications again", F91KeplerTransfer.NOTIFICATIONS, true, this::addNotificationState);
                break;
            case TIME:
                transfers.queue("set time again", F91KeplerTransfer.TIME, true, this::addSetTime);
                break;
            default:
                break;
        }
    }

    /**
     * Write the Watch modes list for this connection's firmware to the UI
     * Config ModeOrder char (Main first, then the ticked modes in list order;
     * see {@link F91KeplerModes}). The watch validates, applies and persists
     * it. Sent on change and, once edited in the app, on every connect
     * (restorePhoneOwnedConfig) so a reflashed or reset watch gets its order
     * back; the firmware ignores an unchanged order without touching flash. The
     * 3.1 screens are sent only to a 3.1 watch (an older one refuses the whole
     * order over one unknown id), and never more modes than the firmware cycles.
     */
    private void addModeOrder(final TransactionBuilder builder) {
        builder.write(F91KeplerConstants.UUID_CHAR_MODE_ORDER,
                      F91KeplerModes.wireOrder(currentModes(), has31(), maxModes()));
    }

    private boolean modesEdited() {
        return F91KeplerModes.isEdited(
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()), has31());
    }

    /** In its own transaction: a refused read must not cancel a restore. The answer: {@link #onModeOrderRead}. */
    private void readModeOrder() {
        final TransactionBuilder builder = createTransactionBuilder("read mode order");
        builder.read(F91KeplerConstants.UUID_CHAR_MODE_ORDER);
        builder.queue();
    }

    /** Shows the watch's order as the app's list, unless the user edited it meanwhile. */
    private void onModeOrderRead(final byte[] value) {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final boolean has31 = has31();
        // The settings screen stores an edit on the main thread.
        new Handler(Looper.getMainLooper()).post(() -> {
            if (F91KeplerModes.adopt(prefs, has31, value)) {
                LOG.info("F91 took over the watch's mode order");
                getDevice().sendDeviceUpdateIntent(getContext());   // an open settings screen shows it
            }
        });
    }

    /** Tell the user when the cycle is over-full and some modes were left out. */
    private void warnIfModesDropped() {
        final int n = F91KeplerModes.droppedCount(currentModes(), has31(), maxModes());
        if (n > 0) {
            GB.toast(getContext(), getContext().getString(R.string.f91_modes_dropped, n, maxModes()),
                     Toast.LENGTH_LONG, GB.WARN);
        }
    }

    private List<String> currentModes() {
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        F91KeplerModes.migrate(prefs);   // a watch that connects before the screen was ever opened
        return F91KeplerModes.order(prefs, has31());
    }

    private int maxModes() {
        return F91KeplerModes.maxOptional(connectedFw);
    }

    /**
     * Write the display brightness step to the UI Config Brightness char (issue
     * #211). The watch applies it immediately and persists it in SNV. Sent on a
     * preference change while connected; a change made while the watch is away
     * sets PREF_BRIGHTNESS_DIRTY and is pushed by restorePhoneOwnedConfig on the
     * next connect. Deliberately not re-pushed blindly on every connect: SW3 on
     * the watch's Flashlight screen changes brightness too.
     */
    private void addBrightness(final TransactionBuilder builder) {
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final int step = modePos(prefs, F91KeplerConstants.PREF_BRIGHTNESS,
                                 F91KeplerConstants.BRIGHTNESS_DEFAULT);
        builder.write(F91KeplerConstants.UUID_CHAR_BRIGHTNESS,
                      F91KeplerProtocol.brightness(step));
    }

    /**
     * Write the scheduled radio-off window to B2F7 (issue #213).
     *
     * Re-pushed on connect as well as on change, which the issue asks for
     * explicitly: a watch that was reflashed or had its SNV wiped gets its sleep
     * window back without the user thinking about it. The write is cheap (5
     * bytes) and the watch ignores a schedule identical to the one it holds.
     *
     * The times are XTimePreference values, i.e. "HH:mm" strings, converted to
     * LOCAL minutes since midnight -- which is what the watch compares against
     * its own clock. Nothing here needs the current time.
     */
    private void addRadioSchedule(final TransactionBuilder builder) {
        final SharedPreferences prefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final boolean enabled = prefs.getBoolean(F91KeplerConstants.PREF_SLEEP_ENABLED, false);
        final int start = F91KeplerProtocol.minutesFromHhMm(
                prefs.getString(F91KeplerConstants.PREF_SLEEP_START, "23:00"), 23 * 60);
        final int end = F91KeplerProtocol.minutesFromHhMm(
                prefs.getString(F91KeplerConstants.PREF_SLEEP_END, "07:00"), 7 * 60);
        builder.write(F91KeplerConstants.UUID_CHAR_RADIO_SCHED,
                      F91KeplerProtocol.radioSchedule(enabled, start, end));
    }

    /**
     * Read a numeric string preference, falling back to {@code def} on absence or
     * garbage. Shared by the mode positions and the brightness step -- both are
     * ListPreferences, i.e. stored as strings.
     */
    private static int modePos(final SharedPreferences prefs, final String key, final int def) {
        try {
            return Integer.parseInt(prefs.getString(key, Integer.toString(def)));
        } catch (final NumberFormatException e) {
            return def;
        }
    }
}
