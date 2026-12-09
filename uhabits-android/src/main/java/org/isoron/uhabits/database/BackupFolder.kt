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
package org.isoron.uhabits.database

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import java.io.File

object BackupFolder {
    /**
     * Resolves the user-selected public backup folder, or null if it is unset,
     * missing or not writable.
     */
    fun resolve(context: Context): DocumentFile? {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val uriString = prefs.getString("publicBackupFolder", null) ?: return null
        val uri = Uri.parse(uriString)
        val dir = if (uri.scheme == "content") {
            DocumentFile.fromTreeUri(context, uri)
        } else {
            DocumentFile.fromFile(File(uri.path!!))
        }
        if (dir == null || !dir.exists() || !dir.canWrite()) return null
        return dir
    }
}
