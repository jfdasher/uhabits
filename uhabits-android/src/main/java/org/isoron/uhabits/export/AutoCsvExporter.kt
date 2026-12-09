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
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.isoron.uhabits.core.io.HabitsCSVExporter
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.database.BackupFolder

class AutoCsvExporter(
    private val context: Context,
    private val habitList: HabitList,
) {
    companion object {
        const val FILENAME = "Loop Habits CSV.zip"
        const val TMP_PREFIX = "Loop Habits CSV.zip.tmp"
        private const val TAG = "AutoCsvExporter"
        private val STRAY_COPY = Regex("""^Loop Habits CSV \(\d+\)\.zip$""")

        // Debounced and daily jobs may run concurrently; serialize the swap.
        private val lock = Mutex()
    }

    suspend fun run(): Boolean = withContext(Dispatchers.IO) {
        try {
            val dir = BackupFolder.resolve(context)
            if (dir == null) {
                Log.w(TAG, "Backup folder not configured or not writable; skipping CSV export")
                return@withContext false
            }
            val bytes = HabitsCSVExporter(habitList, habitList.toList()).writeArchive()
            lock.withLock { write(dir, bytes) }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Automatic CSV export failed", e)
            false
        }
    }

    private fun write(dir: DocumentFile, bytes: ByteArray) {
        dir.listFiles()
            .filter {
                val n = it.name ?: return@filter false
                n.startsWith(TMP_PREFIX) || STRAY_COPY.matches(n)
            }
            .forEach { if (!it.delete()) Log.w(TAG, "Could not delete leftover ${it.name}") }

        val tmp = dir.createFile("application/octet-stream", TMP_PREFIX)
            ?: throw IllegalStateException("Could not create temporary file")
        writeBytes(tmp, bytes)

        val existing = dir.findFile(FILENAME)
        if (existing != null && !existing.delete()) {
            Log.w(TAG, "Could not delete existing $FILENAME before rename")
        }
        if (tmp.renameTo(FILENAME)) {
            val renamed = dir.listFiles().filter { it.name == FILENAME }
            if (renamed.size == 1 && tmp.name == FILENAME) return
            // Provider silently picked another name (e.g. "Loop Habits CSV (1).zip").
            Log.w(TAG, "Rename did not yield $FILENAME (got ${tmp.name}); falling back")
            tmp.delete()
        } else {
            Log.w(TAG, "Rename failed; falling back")
            tmp.delete()
        }

        Log.e(TAG, "Non-atomic fallback: writing $FILENAME directly")
        val target = dir.findFile(FILENAME)
            ?: dir.createFile("application/zip", FILENAME)
            ?: throw IllegalStateException("Could not create $FILENAME")
        writeBytes(target, bytes)
        dir.listFiles()
            .filter { val n = it.name; n != null && (n.startsWith(TMP_PREFIX) || STRAY_COPY.matches(n)) }
            .forEach { it.delete() }
    }

    private fun writeBytes(file: DocumentFile, bytes: ByteArray) {
        val out = context.contentResolver.openOutputStream(file.uri, "wt")
            ?: throw IllegalStateException("Could not open ${file.uri}")
        out.use { it.write(bytes) }
    }
}
