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

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/** A watch's notifications for the life of its pairing in this app process. */
public final class F91KeplerNotificationState {
    private static final int RECENT_MAX = 5; // firmware history ring size
    private final F91KeplerNotificationTracker tracker = new F91KeplerNotificationTracker();
    private final Map<Integer, String> listenerKeys = new HashMap<>();
    private final List<Recent> recent = new ArrayList<>();
    private int lastToken;

    record Recent(int id, String app, String sender, int token) {}

    /** A null key means an SMS or intent without listener dismissals. A listener key can be empty. */
    synchronized void add(final int id, final F91KeplerNotificationTracker.Category category,
                          final String key, final long now, final String app, final String sender) {
        remove(id);
        if (key == null) {
            tracker.addUntracked(id, category, now);
        } else {
            tracker.add(id, category);
            listenerKeys.put(id, key);
        }
        do {
            lastToken = lastToken % 255 + 1;
        } while (idForToken(lastToken) != null);
        recent.add(0, new Recent(id, app, sender, lastToken));
        if (recent.size() > RECENT_MAX) {
            recent.remove(recent.size() - 1);
        }
    }

    synchronized void remove(final int id) {
        tracker.remove(id);
        listenerKeys.remove(id);
        recent.removeIf(entry -> entry.id() == id);
    }

    synchronized Integer idForToken(final int token) {
        for (final Recent entry : recent) {
            if (entry.token() == token) {
                return entry.id();
            }
        }
        return null;
    }

    synchronized byte bitmask() {
        return tracker.bitmask();
    }

    synchronized List<Recent> recent() {
        return new ArrayList<>(recent);
    }

    synchronized boolean hasUntracked() {
        return tracker.hasUntracked();
    }

    synchronized boolean expire(final long now) {
        final List<Integer> expired = tracker.expire(now);
        for (final int id : expired) {
            recent.removeIf(entry -> entry.id() == id);
        }
        return !expired.isEmpty();
    }

    /**
     * Whether a listener notification is still on the phone. Either source can say it is gone:
     * the listener misses removals it skips (outside the notification times, for example).
     *
     * @param listenerSays whether the listener counts it as active, null if it cannot tell
     * @param phoneKeys    the keys the phone shows now, null if they cannot be read
     */
    static boolean isStillShowing(@Nullable final Boolean listenerSays, final String key,
                                  @Nullable final Set<String> phoneKeys) {
        if (Boolean.FALSE.equals(listenerSays)) {
            return false;
        }
        if (phoneKeys == null || phoneKeys.contains(key)) {
            return true;
        }
        return listenerSays != null && key.isEmpty();   // no key to look up: only the listener knows
    }

    /** Forget the listener notifications the phone no longer shows. Reads the phone list at most once. */
    synchronized void dropInactiveNotifications(final IntFunction<Boolean> listenerVouches,
                                                final Supplier<Set<String>> phoneNotificationKeys) {
        if (listenerKeys.isEmpty()) {
            return;
        }
        final Set<String> phoneKeys = phoneNotificationKeys.get();
        for (final var it = listenerKeys.entrySet().iterator(); it.hasNext(); ) {
            final Map.Entry<Integer, String> entry = it.next();
            final int id = entry.getKey();
            if (!isStillShowing(listenerVouches.apply(id), entry.getValue(), phoneKeys)) {
                tracker.remove(id);
                recent.removeIf(item -> item.id() == id);
                it.remove();
            }
        }
    }
}
