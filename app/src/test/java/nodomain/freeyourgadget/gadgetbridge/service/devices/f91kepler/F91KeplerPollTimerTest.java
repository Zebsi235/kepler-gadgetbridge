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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.app.AlarmManager;
import android.app.Application;
import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class F91KeplerPollTimerTest {
    private static final long FIRST_MS = 10_000;
    private static final long INTERVAL_MS = 15 * 60_000;

    private int runs;
    private F91KeplerPollTimer timer;

    @Before
    public void createTimer() {
        runs = 0;
        timer = new F91KeplerPollTimer(RuntimeEnvironment.getApplication(), INTERVAL_MS, () -> runs++);
    }

    private void pass(final long ms) {
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS);
    }

    private Object nextAlarm() {
        return Shadows.shadowOf((AlarmManager) RuntimeEnvironment.getApplication().getSystemService(Context.ALARM_SERVICE))
                .peekNextScheduledAlarm();
    }

    @Test
    public void firstRunThenTheNextIsScheduled() {
        timer.start(FIRST_MS);
        pass(FIRST_MS - 1);
        assertEquals(0, runs);
        pass(1);
        assertEquals(1, runs);
        assertNotNull(nextAlarm());
    }

    @Test
    @Config(sdk = 23)
    public void beforeAndroid7TheHandlerRepeats() {
        timer.start(FIRST_MS);
        pass(FIRST_MS);
        pass(INTERVAL_MS);
        assertEquals(2, runs);
        timer.stop();
        pass(INTERVAL_MS);
        assertEquals(2, runs);
    }

    @Test
    public void startingAgainKeepsOneChain() {
        timer.start(FIRST_MS);
        timer.start(FIRST_MS);
        pass(FIRST_MS);
        assertEquals(1, runs);
    }

    @Test
    public void stopEndsTheChain() {
        timer.start(FIRST_MS);
        pass(FIRST_MS);
        timer.stop();
        assertNull(nextAlarm());
        timer.tick();   // a run that was already on its way
        assertEquals(1, runs);
        assertNull(nextAlarm());
    }

    @Test
    public void aClosedTimerDoesNotStartAgain() {
        timer.close();
        timer.start(FIRST_MS);
        pass(FIRST_MS);
        assertEquals(0, runs);
        assertNull(nextAlarm());
    }
}
