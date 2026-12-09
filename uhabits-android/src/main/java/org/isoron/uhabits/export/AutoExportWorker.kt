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
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.isoron.platform.time.computeToday
import org.isoron.platform.time.setToday
import org.isoron.uhabits.HabitsApplication

class AutoExportWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!HabitsApplication.isComponentInitialized()) return Result.retry()
        val c = HabitsApplication.component
        setToday(computeToday(c.preferences.midnightDelayHours, 0))
        for (h in c.habitList) h.recompute()
        // Failures are logged by the exporter; the next edit or daily run retries.
        AutoCsvExporter(applicationContext, c.habitList).run()
        return Result.success()
    }
}
