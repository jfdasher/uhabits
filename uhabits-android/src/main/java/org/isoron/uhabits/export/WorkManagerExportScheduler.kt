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

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import me.tatarka.inject.annotations.Inject
import org.isoron.platform.time.DateUtils
import org.isoron.uhabits.core.preferences.Preferences
import org.isoron.uhabits.inject.AppContext
import java.time.Duration
import java.util.concurrent.TimeUnit

@Inject
class WorkManagerExportScheduler(
    @AppContext private val context: Context,
    private val preferences: Preferences
) : ExportScheduler {
    companion object {
        const val DEBOUNCE_WORK = "auto-csv-export"
        const val DAILY_WORK = "auto-csv-export-daily"
        val DEBOUNCE_DELAY: Duration = Duration.ofSeconds(30)
    }

    override fun scheduleDebounced() {
        val request = OneTimeWorkRequestBuilder<AutoExportWorker>()
            .setInitialDelay(DEBOUNCE_DELAY)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(DEBOUNCE_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    override fun scheduleDaily() {
        val fiveMinutes = TimeUnit.MINUTES.toMillis(5)
        val start = DateUtils.getStartOfTomorrowWithOffset(preferences.midnightDelayHours, 0)
        val delay = (start + fiveMinutes - System.currentTimeMillis()).coerceAtLeast(0)
        val request = PeriodicWorkRequestBuilder<AutoExportWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(DAILY_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
