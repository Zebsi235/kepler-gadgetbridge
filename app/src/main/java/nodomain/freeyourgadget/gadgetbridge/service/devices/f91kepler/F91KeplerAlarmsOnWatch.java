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

import android.content.SharedPreferences;

import nodomain.freeyourgadget.gadgetbridge.devices.f91kepler.F91KeplerConstants;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;

/**
 * Firmware 3.1: what one watch last accepted from this app for each alarm slot,
 * kept in the watch's own preferences so it survives an app restart.
 *
 * <p>A one-shot that is off on the watch and on in the app has either rung, or
 * was switched on in the app and not sent yet. It rang only if the app's alarm
 * is still what the watch accepted.
 */
final class F91KeplerAlarmsOnWatch {
    private static final int UNKNOWN = -1;

    private final SharedPreferences prefs;

    F91KeplerAlarmsOnWatch(final SharedPreferences prefs) {
        this.prefs = prefs;
    }

    /** The watch took this {@link F91KeplerProtocol#alarmSlot} payload. */
    void accepted(final int slot, final byte[] payload) {
        prefs.edit().putInt(key(slot), pack(payload)).apply();
    }

    /** The watch rang this one-shot and switched it off: switching it on again is a change. */
    void rang(final Alarm alarm) {
        accepted(alarm.getPosition(), F91KeplerProtocol.alarmSlot(
                false, alarm.getHour(), alarm.getMinute(), alarm.getRepetition()));
    }

    /** The app's alarm is unchanged since the watch accepted it; false if nothing is known. */
    boolean holds(final Alarm alarm) {
        return prefs.getInt(key(alarm.getPosition()), UNKNOWN) == pack(F91KeplerProtocol.alarmSlot(
                alarm.getEnabled() && !alarm.getUnused(),
                alarm.getHour(), alarm.getMinute(), alarm.getRepetition()));
    }

    private static String key(final int slot) {
        return F91KeplerConstants.PREF_ALARM_ON_WATCH_PREFIX + slot;
    }

    /** The four payload bytes as one number; never negative, the first is 0 or 1. */
    private static int pack(final byte[] payload) {
        return payload[0] << 24 | payload[1] << 16 | payload[2] << 8 | payload[3];
    }
}
