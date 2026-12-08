/*
 * SonarLint for IntelliJ IDEA
 * Copyright (C) SonarSource Sàrl
 * sonarlint@sonarsource.com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this program; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02
 */
package org.sonarlint.intellij.messages

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class PluginStatusFetchTrackerTests {

    private val tracker = PluginStatusFetchTracker()

    @Test
    fun should_show_the_fetched_statuses_when_nothing_changed_meanwhile() {
        val generation = tracker.startFetch()

        val shown = tracker.fetched(generation, listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))

        assertThat(shown.describe()).containsExactly("JAVA=ACTIVE")
    }

    @Test
    fun should_override_only_the_languages_notified_during_the_fetch() {
        val generation = tracker.startFetch()
        tracker.notified(listOf(status(Language.PYTHON, PluginStateDto.FAILED)))

        val shown = tracker.fetched(
            generation,
            listOf(status(Language.JAVA, PluginStateDto.ACTIVE), status(Language.PYTHON, PluginStateDto.DOWNLOADING))
        )

        assertThat(shown.describe()).containsExactly("JAVA=ACTIVE", "PYTHON=FAILED")
    }

    @Test
    fun should_ignore_notifications_received_before_the_fetch_started() {
        val earlier = tracker.startFetch()
        tracker.notified(listOf(status(Language.JAVA, PluginStateDto.DOWNLOADING)))
        val generation = tracker.startFetch()

        val shown = tracker.fetched(generation, listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))

        assertThat(shown.describe()).containsExactly("JAVA=ACTIVE")
    }

    @Test
    fun should_drop_an_older_fetch_completing_after_a_newer_one() {
        val older = tracker.startFetch()
        val newer = tracker.startFetch()
        tracker.fetched(newer, listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))

        assertThat(tracker.fetched(older, listOf(status(Language.JAVA, PluginStateDto.DOWNLOADING)))).isNull()
    }

    @Test
    fun should_show_an_older_fetch_while_the_newer_one_is_still_in_flight() {
        val older = tracker.startFetch()
        val newer = tracker.startFetch()
        tracker.notified(listOf(status(Language.PYTHON, PluginStateDto.FAILED)))

        val shownFirst = tracker.fetched(
            older,
            listOf(status(Language.JAVA, PluginStateDto.DOWNLOADING), status(Language.PYTHON, PluginStateDto.DOWNLOADING))
        )
        val shownNext = tracker.fetched(
            newer,
            listOf(status(Language.JAVA, PluginStateDto.ACTIVE), status(Language.PYTHON, PluginStateDto.DOWNLOADING))
        )

        assertThat(shownFirst.describe()).containsExactly("JAVA=DOWNLOADING", "PYTHON=FAILED")
        assertThat(shownNext.describe()).containsExactly("JAVA=ACTIVE", "PYTHON=FAILED")
    }

    @Test
    fun should_forget_a_failed_fetch() {
        val failed = tracker.startFetch()
        tracker.notified(listOf(status(Language.JAVA, PluginStateDto.DOWNLOADING)))
        tracker.failed(failed)

        assertThat(tracker.inFlightFetches()).isZero()
    }

    private fun List<PluginStatusDto>?.describe() = orEmpty().map { "${it.language}=${it.state}" }

    private fun status(language: Language, state: PluginStateDto) = PluginStatusDto(language, language.name, state, null, null, null, null)
}
