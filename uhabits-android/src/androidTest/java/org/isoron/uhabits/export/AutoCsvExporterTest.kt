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

import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.isoron.uhabits.BaseAndroidTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class AutoCsvExporterTest : BaseAndroidTest() {
    private lateinit var dir: File
    private lateinit var exporter: AutoCsvExporter

    @Before
    override fun setUp() {
        super.setUp()
        fixtures.createLongHabit()
        dir = File(targetContext.cacheDir, "csv-test-${System.nanoTime()}")
        dir.mkdirs()
        setFolder(dir)
        exporter = AutoCsvExporter(targetContext, habitList)
    }

    @After
    fun clearPref() {
        PreferenceManager.getDefaultSharedPreferences(targetContext)
            .edit().remove("publicBackupFolder").commit()
        dir.deleteRecursively()
    }

    private fun setFolder(f: File) {
        PreferenceManager.getDefaultSharedPreferences(targetContext).edit()
            .putString("publicBackupFolder", Uri.fromFile(f).toString()).commit()
    }

    private fun assertValidZip(f: File) {
        ZipFile(f).use { zip ->
            for (name in listOf("Habits.csv", "Checkmarks.csv", "Scores.csv")) {
                assertNotNull("Missing $name", zip.getEntry(name))
            }
        }
    }

    @Test
    fun writesCanonicalZip() {
        assertTrue(runBlocking { exporter.run() })
        assertEquals(listOf("Loop Habits CSV.zip"), dir.list()!!.toList())
        assertValidZip(File(dir, "Loop Habits CSV.zip"))
    }

    @Test
    fun replacesExistingAndCleansStaleTemp() {
        File(dir, "Loop Habits CSV.zip").writeText("old")
        File(dir, "Loop Habits CSV.zip.tmp").writeText("junk")
        assertTrue(runBlocking { exporter.run() })
        assertEquals(listOf("Loop Habits CSV.zip"), dir.list()!!.toList())
        assertValidZip(File(dir, "Loop Habits CSV.zip"))
    }

    @Test
    fun concurrentRunsLeaveSingleValidZip() {
        val other = AutoCsvExporter(targetContext, habitList)
        runBlocking(Dispatchers.IO) {
            coroutineScope {
                launch { exporter.run() }
                launch { other.run() }
            }
        }
        assertEquals(listOf("Loop Habits CSV.zip"), dir.list()!!.toList())
        assertValidZip(File(dir, "Loop Habits CSV.zip"))
    }

    @Test
    fun skipsWhenNoFolderConfigured() {
        PreferenceManager.getDefaultSharedPreferences(targetContext)
            .edit().remove("publicBackupFolder").commit()
        assertFalse(runBlocking { exporter.run() })
        assertEquals(0, dir.list()!!.size)
    }

    @Test
    fun returnsFalseWhenFolderMissing() {
        setFolder(File(targetContext.cacheDir, "does-not-exist"))
        assertFalse(runBlocking { exporter.run() })
    }
}
