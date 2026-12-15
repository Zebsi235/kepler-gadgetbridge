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

import android.app.AlarmManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.RequiresApi;

/**
 * Runs a task on the main thread at an interval that also counts the time the
 * phone sleeps (a Handler's delay does not). It never wakes the phone: a run
 * that falls due in deep sleep waits until the phone is awake again.
 * The interval is a minimum: some phones give even an exact alarm a window
 * (675 s for 15 min seen on a OnePlus with Android 12), so a run can be late.
 * May be started and stopped from any thread.
 */
final class F91KeplerPollTimer {
    private final Context context;
    private final long intervalMs;
    private final Runnable task;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    /** Null before Android 7, which has no alarm listeners: the handler is used there. */
    private SleepAlarm sleepAlarm;
    private boolean active;
    private boolean closed;

    F91KeplerPollTimer(final Context context, final long intervalMs, final Runnable task) {
        this.context = context;
        this.intervalMs = intervalMs;
        this.task = task;
    }

    /** First run after {@code firstMs}, then every interval. Replaces a running timer. */
    synchronized void start(final long firstMs) {
        stop();
        if (closed) {
            return;
        }
        active = true;
        handler.postDelayed(tick, firstMs);
    }

    synchronized void stop() {
        active = false;
        handler.removeCallbacks(tick);
        if (sleepAlarm != null) {
            sleepAlarm.cancel();
            sleepAlarm = null;
        }
    }

    /** Stop for good: a later {@link #start} does nothing. */
    synchronized void close() {
        closed = true;
        stop();
    }

    void tick() {
        synchronized (this) {
            if (!active) {
                return;
            }
            scheduleNext();
        }
        task.run();
    }

    private void scheduleNext() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (sleepAlarm == null) {
                sleepAlarm = new SleepAlarm();
            }
            sleepAlarm.schedule();
        } else {
            handler.postDelayed(tick, intervalMs);
        }
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private final class SleepAlarm implements AlarmManager.OnAlarmListener {
        private final AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);

        void schedule() {
            // Not a _WAKEUP type: a battery sample is not worth waking the phone for.
            alarms.setExact(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + intervalMs,
                    "f91kepler:poll", this, handler);
        }

        void cancel() {
            alarms.cancel(this);
        }

        @Override
        public void onAlarm() {
            tick();
        }
    }
}
