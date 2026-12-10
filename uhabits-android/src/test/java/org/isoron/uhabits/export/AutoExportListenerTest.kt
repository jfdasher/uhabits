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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.isoron.uhabits.core.commands.Command
import org.isoron.uhabits.core.commands.CommandRunner
import org.isoron.uhabits.core.tasks.CoroutineTaskRunner
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoExportListenerTest {

    private class FakeScheduler : ExportScheduler {
        var debounced = 0
        var daily = 0

        override fun scheduleDebounced() {
            debounced++
        }

        override fun scheduleDaily() {
            daily++
        }
    }

    private lateinit var commandRunner: CommandRunner
    private lateinit var fake: FakeScheduler
    private lateinit var listener: AutoExportListener
    private val cmd = object : Command {
        override fun run() {}
    }

    @Before
    fun setUp() {
        commandRunner = CommandRunner(
            CoroutineTaskRunner(
                mainDispatcher = UnconfinedTestDispatcher(),
                ioDispatcher = UnconfinedTestDispatcher()
            )
        )
        fake = FakeScheduler()
        listener = AutoExportListener(commandRunner, fake)
    }

    @Test
    fun everyCommandReschedules() {
        listener.startListening()
        commandRunner.notifyListeners(cmd)
        commandRunner.notifyListeners(cmd)
        commandRunner.notifyListeners(cmd)
        assertEquals(3, fake.debounced)
    }

    @Test
    fun stopsAfterStopListening() {
        listener.startListening()
        listener.stopListening()
        commandRunner.notifyListeners(cmd)
        assertEquals(0, fake.debounced)
    }
}
