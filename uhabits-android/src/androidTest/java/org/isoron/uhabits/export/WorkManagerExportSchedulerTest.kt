/*
 * Copyright (C) 2016-2025 Álinson Santos Xavier <git@axavier.org>
 *
 * This file is part of Loop Habit Tracker.
 *
 * Loop Habit Tracker is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * Loop Habit Tracker is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.isoron.uhabits.BaseAndroidTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkManagerExportSchedulerTest : BaseAndroidTest() {
    private lateinit var scheduler: WorkManagerExportScheduler

    @Before
    override fun setUp() {
        super.setUp()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            targetContext,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        )
        scheduler = WorkManagerExportScheduler(targetContext, prefs)
    }

    private fun enqueued(name: String) =
        WorkManager.getInstance(targetContext).getWorkInfosForUniqueWork(name).get()
            .filter { it.state == WorkInfo.State.ENQUEUED }

    @Test
    fun debounceReplacesPendingWork() {
        scheduler.scheduleDebounced()
        scheduler.scheduleDebounced()
        assertEquals(1, enqueued(WorkManagerExportScheduler.DEBOUNCE_WORK).size)
    }

    @Test
    fun dailyIsKeptNotDuplicated() {
        scheduler.scheduleDaily()
        val first = enqueued(WorkManagerExportScheduler.DAILY_WORK)
        scheduler.scheduleDaily()
        val second = enqueued(WorkManagerExportScheduler.DAILY_WORK)
        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals(first[0].id, second[0].id)
    }
}
