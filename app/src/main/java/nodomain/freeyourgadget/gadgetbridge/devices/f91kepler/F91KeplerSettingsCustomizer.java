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

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Parcel;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.TwoStatePreference;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsHandler;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.PermissionsUtils;

/**
 * Opens the image screen from the watch's settings (the click is wired here so
 * the activity is launched with the {@link GBDevice} it belongs to), forwards
 * watch-side setting changes to the support class (SEND_KEYS), caps the
 * firmware 3.1 counter-name fields at what the watch can show, and shows each
 * setting only on a watch whose firmware has it ({@link #GATES}).
 *
 * <p>The gated groups are in the screen on every firmware (the coordinator loads
 * them unconditionally) but start hidden; {@link #onDeviceChanged} re-checks
 * the version on every device update, so a watch that connects while the
 * screen is open reveals them the moment its DIS firmware string is read --
 * without reopening the screen. A watch on older firmware, or one whose
 * version is not known yet, never sees them: no hint, no disabled row.
 */
public class F91KeplerSettingsCustomizer implements DeviceSpecificSettingsCustomizer {

    @Override
    public void onPreferenceChange(final Preference preference,
                                   final DeviceSpecificSettingsHandler handler) {
        // Beyond forwarding (SEND_KEYS) the support class does the rest in
        // onSendConfiguration. A new zone changes the name the watch would show.
        if (F91KeplerConstants.PREF_SECOND_ZONE_ID.equals(preference.getKey())) {
            final EditTextPreference name = handler.findPreference(F91KeplerConstants.PREF_SECOND_ZONE_NAME);
            if (name != null && name.getSummaryProvider() != null) {
                name.setSummaryProvider(name.getSummaryProvider());   // re-asks it
            }
        }
    }

    /**
     * Every setting the watch has to hear about when it changes. A key is only
     * forwarded to F91KeplerSupport#onSendConfiguration once a handler is
     * registered for it; without this the watch-side settings (mode order,
     * brightness, sleep window) reached the watch only on the next reconnect.
     * Keys whose preference is absent (a group left out for this firmware) are
     * skipped by addPreferenceHandlerFor. Phone-only settings (alert relay,
     * popup switch) need no entry: the support class reads them when used.
     */
    static final String[] SEND_KEYS = {
            F91KeplerModes.PREF_MODES, F91KeplerModes.PREF_MODES_31,
            F91KeplerConstants.PREF_BRIGHTNESS,
            F91KeplerConstants.PREF_SLEEP_ENABLED, F91KeplerConstants.PREF_SLEEP_START,
            F91KeplerConstants.PREF_SLEEP_END,
            F91KeplerConstants.PREF_WEEKDAY, F91KeplerConstants.PREF_WEEKDAY_LANG,
            F91KeplerConstants.PREF_DATE_LAYOUT,
            F91KeplerConstants.PREF_QUIET_TEXT, F91KeplerConstants.PREF_HOURLY_CHIME,
            F91KeplerConstants.PREF_SECOND_ZONE, F91KeplerConstants.PREF_SECOND_ZONE_ID,
            F91KeplerConstants.PREF_SECOND_ZONE_NAME,
            F91KeplerConstants.PREF_SOUND_MUTE, F91KeplerConstants.PREF_SOUND_CALL,
            F91KeplerConstants.PREF_SOUND_TEXT, F91KeplerConstants.PREF_SOUND_LOWBATT,
            F91KeplerConstants.PREF_SOUND_LOST, F91KeplerConstants.PREF_SOUND_SNOOZE,
            F91KeplerConstants.PREF_SOUND_ALARM_TONE, F91KeplerConstants.PREF_SOUND_CHIME_TONE,
            F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + "0",
            F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + "1",
            F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + "2",
    };

    /**
     * Every setting that needs more than the 3.0.3 baseline, with the first
     * firmware that has it. A setting the connected watch's firmware cannot act on
     * is not shown at all: no hint, no greyed-out row. A watch whose version is not
     * known yet gets the baseline only. Hiding a category hides its children, so a
     * category key covers its whole group; F91KeplerFirmwareGateTest checks that
     * every key in the Kepler settings XMLs is either baseline or covered here.
     */
    static final Map<String, int[]> GATES = new LinkedHashMap<>();

    static {
        // 3.1: UiOptions F2F3, Record F2F4 (counters, forecast), screen ids 10..13
        GATES.put(F91KeplerConstants.PREF_QUIET_TEXT, F91KeplerFirmware.MIN_31);
        GATES.put(F91KeplerConstants.PREF_CATEGORY_FACE_31, F91KeplerFirmware.MIN_31);
        GATES.put(F91KeplerConstants.PREF_CATEGORY_SCREENS_31, F91KeplerFirmware.MIN_31);
        GATES.put(F91KeplerConstants.PREF_CATEGORY_STOPWATCH_31, F91KeplerFirmware.MIN_31);
        GATES.put(F91KeplerModes.PREF_MODES_31, F91KeplerFirmware.MIN_31);
        // 3.2: the case-back piezo and its Record types
        GATES.put(F91KeplerConstants.PREF_CATEGORY_SOUND_32, F91KeplerFirmware.MIN_32);
        GATES.put(F91KeplerConstants.PREF_SOUND_LOST, F91KeplerFirmware.MIN_LOST_ALERT);
        GATES.put(F91KeplerConstants.PREF_SOUND_ALARM_TONE, F91KeplerFirmware.MIN_TONE_CHOICE);
        GATES.put(F91KeplerConstants.PREF_SOUND_CHIME_TONE, F91KeplerFirmware.MIN_TONE_CHOICE);
        // 3.3.2: UiOptions bit 4 + Record ZONE
        GATES.put(F91KeplerConstants.PREF_SECOND_ZONE, F91KeplerFirmware.MIN_SECOND_ZONE);
        GATES.put(F91KeplerConstants.PREF_SECOND_ZONE_ID, F91KeplerFirmware.MIN_SECOND_ZONE);
        GATES.put(F91KeplerConstants.PREF_SECOND_ZONE_NAME, F91KeplerFirmware.MIN_SECOND_ZONE);
        // 3.3.6: UiOptions bit 5, the second date layout
        GATES.put("f91_voice", F91KeplerFirmware.MIN_VOICE);
        GATES.put(F91KeplerConstants.PREF_DATE_LAYOUT, F91KeplerFirmware.MIN_DATE_LAYOUT);
    }

    /** The opposite: shown only while the watch is NOT known to run 3.1 --
     *  the nine-mode list, which the thirteen-mode one replaces. */
    static final String[] KEYS_PRE31 = {
            F91KeplerModes.PREF_MODES,
    };

    /**
     * Whether the setting {@code key} is shown for a watch on {@code firmware}
     * ({@code null}: not known yet, the baseline). Keys outside {@link #GATES}
     * are baseline and always shown, except the pre-3.1 mode list.
     */
    static boolean isVisible(final String key, @Nullable final String firmware) {
        for (final String pre31 : KEYS_PRE31) {
            if (pre31.equals(key)) {
                return !F91KeplerFirmware.has31(firmware);
            }
        }
        final int[] min = GATES.get(key);
        return min == null || F91KeplerFirmware.atLeast(firmware, min);
    }

    /** The hourly chime summary for this firmware: 3.2 also beeps. */
    static int hourlyChimeSummary(@Nullable final String firmware) {
        return F91KeplerFirmware.has32(firmware)
                ? R.string.f91_pref_summary_hourly_chime_beep
                : R.string.f91_pref_summary_hourly_chime;
    }

    /**
     * The Watch modes summary. From 3.3.7 a new phone pairs only after a press on
     * the watch's Bluetooth screen, so it also says to keep that screen. The
     * pre-3.1 list never needs this.
     */
    static String modesSummary(final Context context, @Nullable final String firmware) {
        final String summary = context.getString(R.string.f91_pref_summary_modes_31);
        return F91KeplerFirmware.hasPairingPress(firmware)
                ? summary + "\n" + context.getString(R.string.f91_pref_summary_modes_keep_bluetooth)
                : summary;
    }

    @Override
    public void onDeviceChanged(final DeviceSpecificSettingsHandler handler) {
        // Fired on every GBDevice update, including the one right after the
        // firmware version was read on connect (GBDeviceEventVersionInfo).
        applyFirmwareVisibility(handler);
        showSoundSwitches(handler);
        showModes(handler);
        showLive(handler, null);
        enableControls(handler);
        showCounterValues(handler);
        showLaps(handler);
    }

    /**
     * Each counter's name with the watch's current count, e.g. "Coffee, now at 12".
     * The count is what the last read brought (connect, every 15 min, screen opened).
     */
    private static void showCounterValues(final DeviceSpecificSettingsHandler handler) {
        final GBDevice device = handler.getDevice();
        if (device == null) {
            return;
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        for (int i = 0; i < F91KeplerConstants.COUNTERS; i++) {
            final EditTextPreference name =
                    handler.findPreference(F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + i);
            if (name == null) {
                continue;
            }
            final String valueKey = F91KeplerConstants.PREF_COUNTER_VALUE_PREFIX + i;
            name.setSummaryProvider(pref -> counterSummary(pref.getContext(),
                    ((EditTextPreference) pref).getText(), prefs.getInt(valueKey, -1)));
        }
    }

    /** The stopwatch laps from the last read, latest first, one per line. */
    private static void showLaps(final DeviceSpecificSettingsHandler handler) {
        final GBDevice device = handler.getDevice();
        final Preference pref = handler.findPreference(F91KeplerConstants.PREF_STOPWATCH_LAPS);
        if (device == null || pref == null) {
            return;
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        pref.setSummary(lapsSummary(pref.getContext(),
                F91KeplerLaps.load(prefs.getString(F91KeplerConstants.PREF_STOPWATCH_LAPS, null))));
    }

    static String lapsSummary(final Context context, @Nullable final List<F91KeplerLaps.Lap> laps) {
        if (laps == null) {
            return context.getString(R.string.f91_pref_summary_stopwatch_laps_unread);
        }
        if (laps.isEmpty()) {
            return context.getString(R.string.f91_pref_summary_stopwatch_no_laps);
        }
        final StringBuilder sb = new StringBuilder();
        for (final F91KeplerLaps.Lap lap : laps) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(context.getString(R.string.f91_pref_summary_stopwatch_lap, lap.number,
                    F91KeplerLaps.time(lap.splitMs), F91KeplerLaps.time(lap.totalMs)));
        }
        return sb.toString();
    }

    static String counterSummary(final Context context, @Nullable final String name, final int value) {
        if (name == null || name.trim().isEmpty()) {
            return context.getString(R.string.f91_pref_summary_counter_unnamed);
        }
        return value < 0 ? name : context.getString(R.string.f91_pref_summary_counter_value, name, value);
    }

    // --- Live picture ------------------------------------------------------------

    private static void setUpLive(final DeviceSpecificSettingsHandler handler) {
        final ListPreference preset = handler.findPreference(F91KeplerConstants.PREF_LIVE_PRESET);
        final Preference send = handler.findPreference(F91KeplerConstants.PREF_LIVE_SEND);
        if (preset == null || send == null) {
            return;
        }
        hideTodoWithoutTaskApp(handler.getContext(), preset);
        setUpPrices(handler);
        handler.addPreferenceHandlerFor(F91KeplerConstants.PREF_LIVE_PRESET, (pref, newValue) -> {
            final String value = String.valueOf(newValue);
            askForAccess(handler, F91KeplerLivePicture.Preset.from(value), false);
            showLive(handler, value);
            return true;
        });
        send.setOnPreferenceClickListener(pref -> {
            if (askForAccess(handler, F91KeplerLivePicture.Preset.from(preset.getValue()), true)) {
                return true;            // asked; Send again once allowed
            }
            handler.notifyPreferenceChanged(F91KeplerConstants.PREF_LIVE_SEND);
            return true;
        });
        showLive(handler, null);
    }

    /** Coin, price service, symbol, key: each change redraws the card at once. */
    private static void setUpPrices(final DeviceSpecificSettingsHandler handler) {
        final EditTextPreference coin = handler.findPreference(F91KeplerConstants.PREF_LIVE_COIN);
        final EditTextPreference symbol = handler.findPreference(F91KeplerConstants.PREF_LIVE_STOCK_SYMBOL);
        final EditTextPreference key = handler.findPreference(F91KeplerConstants.PREF_LIVE_STOCK_KEY);
        final ListPreference service = handler.findPreference(F91KeplerConstants.PREF_LIVE_STOCK_SERVICE);
        final Preference getKey = handler.findPreference(F91KeplerConstants.PREF_LIVE_GET_KEY);
        if (coin == null || symbol == null || key == null || service == null || getKey == null) {
            return;
        }
        final EditTextPreference.OnBindEditTextListener upper = editText -> {
            editText.setSingleLine(true);
            editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        };
        coin.setOnBindEditTextListener(upper);
        symbol.setOnBindEditTextListener(upper);
        key.setOnBindEditTextListener(editText -> {
            editText.setSingleLine(true);
            editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        });
        // Never shows the key itself.
        key.setSummaryProvider(p -> p.getContext().getString(
                ((EditTextPreference) p).getText() == null || ((EditTextPreference) p).getText().trim().isEmpty()
                        ? R.string.f91_pref_summary_live_key_unset : R.string.f91_pref_summary_live_key_set));
        handler.addPreferenceHandlerFor(F91KeplerConstants.PREF_LIVE_COIN);
        handler.addPreferenceHandlerFor(F91KeplerConstants.PREF_LIVE_STOCK_SYMBOL);
        handler.addPreferenceHandlerFor(F91KeplerConstants.PREF_LIVE_STOCK_KEY);
        handler.addPreferenceHandlerFor(F91KeplerConstants.PREF_LIVE_STOCK_SERVICE, (pref, newValue) -> true);
        getKey.setOnPreferenceClickListener(pref -> {
            final String url = F91KeplerLiveQuote.StockService.from(service.getValue()).signUp;
            try {
                handler.getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (final android.content.ActivityNotFoundException e) {
                GB.toast(handler.getContext(), url, Toast.LENGTH_LONG, GB.INFO);
            }
            return true;
        });
    }

    /**
     * Asks for the access {@code preset} reads with, when it is missing. Returns
     * whether it asked. {@code tapped}: the user pressed Send, so also say what
     * is missing (Android shows no dialog once access was refused for good).
     */
    private static boolean askForAccess(final DeviceSpecificSettingsHandler handler,
                                        final F91KeplerLivePicture.Preset preset, final boolean tapped) {
        final Context context = handler.getContext();
        final String[] wanted;
        final int hint;
        switch (preset) {
            case NEXT_EVENT:
                wanted = new String[]{Manifest.permission.READ_CALENDAR};
                hint = R.string.f91_live_allow_calendar;
                break;
            case TODO:
                wanted = todoPermissions(context);
                hint = R.string.f91_live_allow_tasks;
                break;
            case CRYPTO:
            case STOCK:
                // Prices always come through the Internet Helper: GB asks for its
                // permission only on the start screen, and that ask can be switched off.
                if (!AndroidUtils.isPackageInstalled(PermissionsUtils.PACKAGE_INTERNET_HELPER)) {
                    return false;
                }
                wanted = new String[]{PermissionsUtils.CUSTOM_PERM_INTERNET_HELPER};
                hint = R.string.f91_live_allow_helper;
                break;
            default:
                return false;
        }
        final java.util.List<String> missing = new java.util.ArrayList<>();
        for (final String p : wanted) {
            if (context.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                missing.add(p);
            }
        }
        // To-do: one task app allowed is enough.
        if (missing.isEmpty() || (preset == F91KeplerLivePicture.Preset.TODO && missing.size() < wanted.length)) {
            return false;
        }
        if (context instanceof Activity) {
            ActivityCompat.requestPermissions((Activity) context, missing.toArray(new String[0]), 0);
        }
        if (tapped || !(context instanceof Activity)) {
            GB.toast(context, context.getString(hint), Toast.LENGTH_LONG, GB.INFO);
        }
        return true;
    }

    /** To do is offered only with a task app installed (or while it is the choice). */
    private static void hideTodoWithoutTaskApp(final Context context, final ListPreference preset) {
        if (todoPermissions(context).length > 0
                || F91KeplerLivePicture.Preset.TODO.value.equals(preset.getValue())) {
            return;
        }
        final CharSequence[] entries = preset.getEntries();
        final CharSequence[] values = preset.getEntryValues();
        final java.util.List<CharSequence> e = new java.util.ArrayList<>();
        final java.util.List<CharSequence> v = new java.util.ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            if (!F91KeplerLivePicture.Preset.TODO.value.equals(values[i].toString())) {
                e.add(entries[i]);
                v.add(values[i]);
            }
        }
        preset.setEntries(e.toArray(new CharSequence[0]));
        preset.setEntryValues(v.toArray(new CharSequence[0]));
    }

    /** The read permissions of the task apps that are installed. */
    private static String[] todoPermissions(final Context context) {
        final java.util.List<String> out = new java.util.ArrayList<>();
        final PackageManager pm = context.getPackageManager();
        if (pm.resolveContentProvider("org.tasks.api", 0) != null
                || pm.resolveContentProvider("org.tasks", 0) != null) {
            out.add("org.tasks.permission.READ_TASKS");
        }
        if (pm.resolveContentProvider("org.dmfs.tasks", 0) != null) {
            out.add("org.dmfs.permission.READ_TASKS");
        }
        return out.toArray(new String[0]);
    }

    private static void setVisible(final DeviceSpecificSettingsHandler handler, final String key,
                                   final boolean visible) {
        final Preference p = handler.findPreference(key);
        if (p != null) {
            p.setVisible(visible);
        }
    }

    /** Send is shown with a picture chosen; its summary is the last problem or what is drawn. */
    private static void showLive(final DeviceSpecificSettingsHandler handler, @Nullable final String newValue) {
        final ListPreference preset = handler.findPreference(F91KeplerConstants.PREF_LIVE_PRESET);
        final Preference send = handler.findPreference(F91KeplerConstants.PREF_LIVE_SEND);
        final GBDevice device = handler.getDevice();
        if (preset == null || send == null || device == null) {
            return;
        }
        final F91KeplerLivePicture.Preset p = F91KeplerLivePicture.Preset.from(
                newValue != null ? newValue : preset.getValue());
        send.setVisible(p != F91KeplerLivePicture.Preset.OFF);
        final boolean stock = p == F91KeplerLivePicture.Preset.STOCK;
        setVisible(handler, F91KeplerConstants.PREF_LIVE_COIN, p == F91KeplerLivePicture.Preset.CRYPTO);
        setVisible(handler, F91KeplerConstants.PREF_LIVE_STOCK_SERVICE, stock);
        setVisible(handler, F91KeplerConstants.PREF_LIVE_STOCK_SYMBOL, stock);
        setVisible(handler, F91KeplerConstants.PREF_LIVE_STOCK_KEY, stock);
        setVisible(handler, F91KeplerConstants.PREF_LIVE_GET_KEY, stock);
        final String status = newValue != null ? "" : GBApplication.getDeviceSpecificSharedPrefs(
                device.getAddress()).getString(F91KeplerConstants.PREF_LIVE_STATUS, "");
        if (status != null && !status.isEmpty()) {
            send.setSummary(status);
        } else if (p == F91KeplerLivePicture.Preset.NEXT_EVENT) {
            send.setSummary(R.string.f91_pref_summary_live_calendar);
        } else if (p == F91KeplerLivePicture.Preset.TODO) {
            send.setSummary(R.string.f91_pref_summary_live_todo);
        } else if (p == F91KeplerLivePicture.Preset.CRYPTO) {
            send.setSummary(R.string.f91_pref_summary_live_crypto);
        } else if (p == F91KeplerLivePicture.Preset.STOCK) {
            send.setSummary(R.string.f91_pref_summary_live_stock);
        } else {
            send.setSummary(null);
        }
    }

    // --- Light up, restart, clear pairings ---------------------------------------------

    private static final String[] CONTROL_KEYS = {
            F91KeplerConstants.PREF_LIGHT_UP, F91KeplerConstants.PREF_RESTART,
            F91KeplerConstants.PREF_CLEAR_PAIRINGS,
    };

    private static void setUpControls(final DeviceSpecificSettingsHandler handler) {
        final Preference light = handler.findPreference(F91KeplerConstants.PREF_LIGHT_UP);
        final Preference restart = handler.findPreference(F91KeplerConstants.PREF_RESTART);
        final Preference clear = handler.findPreference(F91KeplerConstants.PREF_CLEAR_PAIRINGS);
        if (light == null || restart == null || clear == null) {
            return;
        }
        light.setOnPreferenceClickListener(pref -> {
            send(handler, F91KeplerConstants.PREF_LIGHT_UP);
            return true;
        });
        restart.setOnPreferenceClickListener(pref -> {
            confirm(handler, R.string.f91_restart_confirm_title, R.string.f91_restart_confirm_message,
                    R.string.f91_pref_title_restart, F91KeplerConstants.PREF_RESTART);
            return true;
        });
        clear.setOnPreferenceClickListener(pref -> {
            confirm(handler, R.string.f91_clear_pairings_confirm_title,
                    R.string.f91_clear_pairings_confirm_message, R.string.f91_pref_title_clear_pairings,
                    F91KeplerConstants.PREF_CLEAR_PAIRINGS);
            return true;
        });
        enableControls(handler);
    }

    /** The buttons work only on a connected watch. */
    private static void enableControls(final DeviceSpecificSettingsHandler handler) {
        final GBDevice device = handler.getDevice();
        final boolean ready = device != null && device.isInitialized();
        for (final String key : CONTROL_KEYS) {
            final Preference p = handler.findPreference(key);
            if (p != null) {
                p.setEnabled(ready);
            }
        }
    }

    private static void confirm(final DeviceSpecificSettingsHandler handler, final int title,
                                final int message, final int action, final String key) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(handler.getContext())
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(action, (dialog, which) -> send(handler, key))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void send(final DeviceSpecificSettingsHandler handler, final String key) {
        final GBDevice device = handler.getDevice();
        if (device == null || !device.isInitialized()) {
            GB.toast(handler.getContext(), handler.getContext().getString(R.string.f91_control_not_connected),
                    Toast.LENGTH_SHORT, GB.INFO);
            return;
        }
        handler.notifyPreferenceChanged(key);
    }

    /**
     * A setting the watch also holds, changed while it is not connected: flagged so
     * the next connect writes it instead of adopting the watch's value. The flags
     * are the ones the support class sets when it gets the change itself.
     */
    static void markChangedWhileAway(final SharedPreferences prefs, @Nullable final String key) {
        if (key == null) {
            return;
        }
        switch (key) {
            case F91KeplerConstants.PREF_BRIGHTNESS:
                prefs.edit().putBoolean(F91KeplerConstants.PREF_BRIGHTNESS_DIRTY, true).apply();
                break;
            case F91KeplerConstants.PREF_SOUND_SNOOZE:
                prefs.edit().putBoolean(F91KeplerConstants.PREF_SOUND_SNOOZE_DIRTY, true).apply();
                break;
            case F91KeplerConstants.PREF_SOUND_ALARM_TONE:
                prefs.edit().putBoolean(F91KeplerConstants.PREF_SOUND_ALARM_TONE_DIRTY, true).apply();
                break;
            case F91KeplerConstants.PREF_SOUND_CHIME_TONE:
                prefs.edit().putBoolean(F91KeplerConstants.PREF_SOUND_CHIME_TONE_DIRTY, true).apply();
                break;
            case F91KeplerConstants.PREF_SOUND_MUTE:
            case F91KeplerConstants.PREF_SOUND_CALL:
            case F91KeplerConstants.PREF_SOUND_TEXT:
            case F91KeplerConstants.PREF_SOUND_LOWBATT:
            case F91KeplerConstants.PREF_SOUND_LOST: {
                final Set<String> dirty = new java.util.HashSet<>(prefs.getStringSet(
                        F91KeplerConstants.PREF_SOUND_DIRTY_KEYS, Collections.emptySet()));
                if (dirty.add(key)) {
                    prefs.edit().putStringSet(F91KeplerConstants.PREF_SOUND_DIRTY_KEYS, dirty).apply();
                }
                break;
            }
            default:
                break;
        }
    }

    /** The sound switches as stored: the support class adopts the watch's values on connect. */
    private static void showSoundSwitches(final DeviceSpecificSettingsHandler handler) {
        final GBDevice device = handler.getDevice();
        if (device == null) {
            return;
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        final String[] keys = {F91KeplerConstants.PREF_SOUND_MUTE, F91KeplerConstants.PREF_SOUND_CALL,
                F91KeplerConstants.PREF_SOUND_TEXT, F91KeplerConstants.PREF_SOUND_LOWBATT,
                F91KeplerConstants.PREF_SOUND_LOST};
        final boolean[] defaults = {false, true, true, false, false};
        for (int i = 0; i < keys.length; i++) {
            final Preference pref = handler.findPreference(keys[i]);
            if (pref instanceof TwoStatePreference) {
                ((TwoStatePreference) pref).setChecked(prefs.getBoolean(keys[i], defaults[i]));
            }
        }
        final Preference snooze = handler.findPreference(F91KeplerConstants.PREF_SOUND_SNOOZE);
        if (snooze instanceof ListPreference) {
            final ListPreference list = (ListPreference) snooze;
            final String v = prefs.getString(F91KeplerConstants.PREF_SOUND_SNOOZE, "9");
            if (list.findIndexOfValue(v) >= 0) {
                list.setValue(v);           // a value the list does not offer is left as shown
            }
        }
    }

    /** The Watch modes lists as stored: the watch's order may have been taken over since the screen opened. */
    private static void showModes(final DeviceSpecificSettingsHandler handler) {
        final GBDevice device = handler.getDevice();
        if (device == null) {
            return;
        }
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        for (final String key : new String[]{F91KeplerModes.PREF_MODES, F91KeplerModes.PREF_MODES_31}) {
            final Preference pref = handler.findPreference(key);
            final String stored = prefs.getString(key, null);
            if (pref instanceof ListPreference && stored != null) {
                ((ListPreference) pref).setValue(stored);
            }
        }
    }

    /** Show each gated setting iff the watch's firmware has it (see {@link #GATES}). */
    private static void applyFirmwareVisibility(final DeviceSpecificSettingsHandler handler) {
        final GBDevice device = handler.getDevice();
        final String fw = device != null ? device.getFirmwareVersion() : null;
        for (final String key : GATES.keySet()) {
            final Preference pref = handler.findPreference(key);
            if (pref != null) {
                if ("f91_voice".equals(key)) {
                    pref.setVisible(isVisible(key, fw) && device != null
                            && nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceStore.get(device.getAddress()).visible(device.isInitialized()));
                    pref.setOnPreferenceClickListener(p -> {
                        Intent intent = new Intent(handler.getContext(), nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoiceActivity.class);
                        intent.putExtra(GBDevice.EXTRA_DEVICE, device);
                        handler.getContext().startActivity(intent);
                        return true;
                    });
                } else pref.setVisible(isVisible(key, fw));
            }
        }
        for (final String key : KEYS_PRE31) {
            final Preference pref = handler.findPreference(key);
            if (pref != null) {
                pref.setVisible(isVisible(key, fw));
            }
        }
        final Preference chime = handler.findPreference(F91KeplerConstants.PREF_HOURLY_CHIME);
        if (chime != null) {
            chime.setSummary(hourlyChimeSummary(fw));
        }
        final Preference modes = handler.findPreference(F91KeplerModes.PREF_MODES_31);
        if (modes != null) {
            modes.setSummary(modesSummary(modes.getContext(), fw));
        }
    }

    /** The zone list from the phone's zones, and the name field with the name it will show. */
    private static void setUpSecondZone(final DeviceSpecificSettingsHandler handler) {
        final ListPreference zone = handler.findPreference(F91KeplerConstants.PREF_SECOND_ZONE_ID);
        if (zone != null) {
            final List<String> ids = F91KeplerZone.pickerIds();
            final long now = System.currentTimeMillis();
            final CharSequence[] labels = new CharSequence[ids.size()];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = F91KeplerZone.label(ids.get(i), now);
            }
            zone.setEntries(labels);
            zone.setEntryValues(ids.toArray(new CharSequence[0]));
        }
        final EditTextPreference name = handler.findPreference(F91KeplerConstants.PREF_SECOND_ZONE_NAME);
        if (name != null) {
            name.setOnBindEditTextListener(editText -> editText.setFilters(new InputFilter[]{
                    new InputFilter.AllCaps(), new InputFilter.LengthFilter(3)}));
            name.setSummaryProvider(pref -> {
                final String id = zone != null && zone.getValue() != null ? zone.getValue() : "";
                return id.isEmpty() ? null : handler.getContext().getString(
                        R.string.f91_pref_summary_second_zone_name,
                        F91KeplerZone.name(((EditTextPreference) pref).getText(), id));
            });
        }
    }

    @Override
    public void customizeSettings(final DeviceSpecificSettingsHandler handler, final Prefs prefs,
                                  final String rootKey) {
        applyFirmwareVisibility(handler);
        setUpControls(handler);
        for (final String key : SEND_KEYS) {
            // The listener runs only for a change the user makes (not when the screen
            // loads). With the phone's Bluetooth off Gadgetbridge has no support object
            // for the watch, so onSendConfiguration never runs: remember it here.
            handler.addPreferenceHandlerFor(key, (preference, newValue) -> {
                final GBDevice device = handler.getDevice();
                if (device != null && !device.isConnected()) {
                    markChangedWhileAway(GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()), key);
                }
                if (device != null && (F91KeplerModes.PREF_MODES.equals(key) || F91KeplerModes.PREF_MODES_31.equals(key))) {
                    F91KeplerModes.onListChanged(GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()),
                            key, String.join(",", (CharSequence[]) newValue));
                }
                return true;
            });
        }
        // Counter names: at most 10 characters on the watch. The field stops
        // there; the support class still sanitizes (ASCII only) before sending.
        for (int i = 0; i < F91KeplerConstants.COUNTERS; i++) {
            final EditTextPreference name =
                    handler.findPreference(F91KeplerConstants.PREF_COUNTER_NAME_PREFIX + i);
            if (name != null) {
                name.setOnBindEditTextListener(editText -> editText.setFilters(new InputFilter[]{
                        new InputFilter.LengthFilter(F91KeplerConstants.COUNTER_NAME_MAX)}));
            }
        }
        showCounterValues(handler);
        showLaps(handler);
        // Fresh counts and laps while the screen is open; the answers come back as a device update.
        final GBDevice device = handler.getDevice();
        if (device != null && device.isInitialized()
                && F91KeplerFirmware.has31(device.getFirmwareVersion())) {
            GBApplication.deviceService(device).onReadConfiguration(F91KeplerConstants.READ_COUNTERS);
            GBApplication.deviceService(device).onReadConfiguration(F91KeplerConstants.READ_LAPS);
        }
        setUpSecondZone(handler);
        final Preference soundTest = handler.findPreference(F91KeplerConstants.PREF_SOUND_TEST);
        if (soundTest != null) {
            soundTest.setOnPreferenceClickListener(preference -> {
                final GBDevice d = handler.getDevice();
                if (d != null && d.isInitialized()) {
                    handler.notifyPreferenceChanged(F91KeplerConstants.PREF_SOUND_TEST);
                } else {
                    // Without a link the request would be dropped without a word.
                    GB.toast(handler.getContext(), handler.getContext().getString(R.string.f91_sound_test_connect),
                             Toast.LENGTH_SHORT, GB.INFO);
                }
                return true;
            });
        }
        setUpLive(handler);
        final Preference imageUpload = handler.findPreference(F91KeplerConstants.PREF_IMAGE_UPLOAD);
        if (imageUpload == null) {
            return;
        }
        imageUpload.setOnPreferenceClickListener(preference -> {
            // Deliberately not gated on the connection: an image picked while the
            // watch is away is stored and pushed on the next connect, the same way
            // weather and the notification list are.
            final Intent intent = new Intent(handler.getContext(), F91KeplerImageActivity.class);
            intent.putExtra(GBDevice.EXTRA_DEVICE, handler.getDevice());
            handler.getContext().startActivity(intent);
            return true;
        });
    }

    @Override
    public Set<String> getPreferenceKeysWithSummary() {
        return Collections.emptySet();
    }

    public static final Creator<F91KeplerSettingsCustomizer> CREATOR =
            new Creator<F91KeplerSettingsCustomizer>() {
                @Override
                public F91KeplerSettingsCustomizer createFromParcel(final Parcel in) {
                    return new F91KeplerSettingsCustomizer();
                }

                @Override
                public F91KeplerSettingsCustomizer[] newArray(final int size) {
                    return new F91KeplerSettingsCustomizer[size];
                }
            };

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull final Parcel dest, final int flags) {
        // Stateless.
    }
}
