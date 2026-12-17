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

import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_CALL;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_DIRTY_KEYS;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_LOST;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_LOWBATT;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_MUTE;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.PREF_SOUND_TEXT;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.SND_CALL;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.SND_LOST;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.SND_LOWBATT;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.SND_SILENT;
import static nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants.SND_TEXT;

/** The app's switches in the watch's SOUND_CFG record. Pending edits live with the watch's preferences. */
public enum F91KeplerSoundSwitch {
    MUTE(PREF_SOUND_MUTE, SND_SILENT, false),
    CALL(PREF_SOUND_CALL, SND_CALL, true),
    TEXT(PREF_SOUND_TEXT, SND_TEXT, true),
    LOW_BATTERY(PREF_SOUND_LOWBATT, SND_LOWBATT, false),
    LOST(PREF_SOUND_LOST, SND_LOST, false);

    public final String key;
    public final int bit;
    private final boolean defaultValue;
    private final String revisionKey;

    F91KeplerSoundSwitch(final String key, final int bit, final boolean defaultValue) {
        this.key = key;
        this.bit = bit;
        this.defaultValue = defaultValue;
        this.revisionKey = key + "_revision";
    }

    @Nullable
    public static F91KeplerSoundSwitch forKey(final String key) {
        for (final F91KeplerSoundSwitch setting : values()) {
            if (setting.key.equals(key)) {
                return setting;
            }
        }
        return null;
    }

    public boolean enabled(final SharedPreferences prefs) {
        return prefs.getBoolean(key, defaultValue);
    }

    public long revision(final SharedPreferences prefs) {
        // A pending edit saved by an older app has revision zero.
        return prefs.getLong(revisionKey, 0);
    }

    public static Set<String> pendingKeys(final SharedPreferences prefs) {
        return prefs.getStringSet(PREF_SOUND_DIRTY_KEYS, Collections.emptySet());
    }

    /** The settings screen supplies the new value. The service can also send a value already stored. */
    public void markPending(final SharedPreferences prefs, @Nullable final Boolean newValue) {
        synchronized (prefs) {
            final Set<String> pending = new HashSet<>(pendingKeys(prefs));
            pending.add(key);
            final SharedPreferences.Editor edit = prefs.edit()
                    .putStringSet(PREF_SOUND_DIRTY_KEYS, pending)
                    .putLong(revisionKey, revision(prefs) + 1);
            if (newValue != null) {
                edit.putBoolean(key, newValue);
            }
            edit.apply();
        }
    }

    public static void acknowledge(final SharedPreferences prefs, final Map<F91KeplerSoundSwitch, Long> written) {
        synchronized (prefs) {
            final Set<String> pending = new HashSet<>(pendingKeys(prefs));
            for (final Map.Entry<F91KeplerSoundSwitch, Long> entry : written.entrySet()) {
                final F91KeplerSoundSwitch setting = entry.getKey();
                if (setting.revision(prefs) == entry.getValue()) {
                    pending.remove(setting.key);
                }
            }
            prefs.edit().putStringSet(PREF_SOUND_DIRTY_KEYS, pending).apply();
        }
    }
}
