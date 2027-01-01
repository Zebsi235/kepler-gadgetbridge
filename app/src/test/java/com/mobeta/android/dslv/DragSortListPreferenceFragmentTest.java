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
package com.mobeta.android.dslv;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import android.widget.ArrayAdapter;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/** OK in the list dialog while the value may have been updated behind it. */
public class DragSortListPreferenceFragmentTest extends TestBase {
    private DragSortListPreference preference;
    private DragSortListPreferenceFragment dialog;
    private List<String> events;
    /** Written behind the preference's back; null: as the preference has it. */
    private String stored;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        events = new ArrayList<>();
        stored = null;
        preference = new DragSortListPreference(app, null) {
            @Override
            String getStoredValue() {
                return stored != null ? stored : getValue();
            }
        };
        preference.setEntries(new CharSequence[]{"A", "B"});
        preference.setEntryValues(new CharSequence[]{"a", "b"});
        preference.setValue("a,b");
        preference.setOnPreferenceChangeListener((pref, value) -> {
            events.add(DragSortListPreference.join(Arrays.asList((CharSequence[]) value)));
            return true;
        });
    }

    /** The dialog as filled from "a,b", now showing these entries, all ticked. */
    private void open(final String... entries) {
        dialog = spy(new DragSortListPreferenceFragment());
        doReturn(preference).when(dialog).getPreference();
        dialog.mShownValue = preference.getValue();
        dialog.mAdapter = new ArrayAdapter<>(app, 0, new ArrayList<CharSequence>(Arrays.asList(entries)));
        dialog.mListView = mock(DragSortListView.class);
        when(dialog.mListView.isItemChecked(anyInt())).thenReturn(true);
    }

    @Test
    public void unchangedKeepsAValueUpdatedMeanwhile() {
        open("A", "B");
        preference.setValue("b");
        dialog.onDialogClosed(true);
        assertEquals("b", preference.getValue());
        assertEquals(0, events.size());
    }

    /** The new value is stored, but the preference has not been told yet. */
    @Test
    public void unchangedKeepsAValueStoredMeanwhile() {
        open("A", "B");
        stored = "b";
        dialog.onDialogClosed(true);
        assertEquals(0, events.size());
    }

    @Test
    public void aChangeWinsOverAValueUpdatedMeanwhile() {
        open("B", "A");
        preference.setValue("b");
        dialog.onDialogClosed(true);
        assertEquals("b,a", preference.getValue());
        assertEquals(Arrays.asList("b,a"), events);
    }

    @Test
    public void withoutAnUpdateOkStillReportsTheValue() {
        open("A", "B");
        dialog.onDialogClosed(true);
        assertEquals(Arrays.asList("a,b"), events);
    }
}
