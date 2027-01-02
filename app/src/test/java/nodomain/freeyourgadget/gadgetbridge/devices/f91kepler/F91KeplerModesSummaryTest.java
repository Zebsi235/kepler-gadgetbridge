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

import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import nodomain.freeyourgadget.gadgetbridge.R;

/** From 3.3.7 the Watch modes summary also says to keep the Bluetooth screen. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class F91KeplerModesSummaryTest {

    private static String summary(final String firmware) {
        return F91KeplerSettingsCustomizer.modesSummary(RuntimeEnvironment.getApplication(), firmware);
    }

    private static void check(final String note) {
        final Context context = RuntimeEnvironment.getApplication();
        final String plain = context.getString(R.string.f91_pref_summary_modes_31);
        assertEquals(plain, summary(null));
        assertEquals(plain, summary("3.3.6"));
        assertEquals(plain + "\n" + note, summary("3.3.7"));
        assertEquals(plain + "\n" + note, summary("3.3.8-bl"));
    }

    @Test
    public void noteFrom337() {
        check("Keep the Bluetooth screen: you need it to pair a new phone.");
    }

    @Test
    @Config(qualifiers = "de")
    public void noteInGerman() {
        check("Behalte die Bluetooth-Ansicht: Du brauchst sie, um ein neues Telefon zu koppeln.");
    }
}
