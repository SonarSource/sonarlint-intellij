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
package org.sonarlint.intellij.config.project.supported.languages

import java.util.concurrent.CompletableFuture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class PluginStatusModelTests {

    private val fetches = mutableListOf<CompletableFuture<List<PluginStatusDto>>>()
    private val failures = mutableListOf<Throwable>()
    private val model = PluginStatusModel(
        { CompletableFuture<List<PluginStatusDto>>().also { fetches.add(it) } },
        { failures.add(it) },
        { update -> update() },
    )
    private val shown = mutableListOf<List<String>>()

    init {
        model.onChange { statuses -> shown.add(statuses.describe()) }
    }

    @Test
    fun should_show_the_fetched_statuses_when_nothing_changed_meanwhile() {
        model.refresh()

        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))

        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE")
        assertThat(shown).containsExactly(listOf("JAVA=ACTIVE"))
    }

    @Test
    fun should_merge_a_push_for_some_languages_into_the_shown_statuses() {
        model.refresh()
        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE), status(Language.PYTHON, PluginStateDto.DOWNLOADING)))

        model.pushed(listOf(status(Language.PYTHON, PluginStateDto.ACTIVE), status(Language.GO, PluginStateDto.DOWNLOADING)))

        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE", "PYTHON=ACTIVE", "GO=DOWNLOADING")
    }

    @Test
    fun should_keep_a_newer_push_over_the_fetch_in_flight_for_its_languages_only() {
        model.refresh()
        model.pushed(listOf(status(Language.PYTHON, PluginStateDto.FAILED)))

        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE), status(Language.PYTHON, PluginStateDto.DOWNLOADING)))

        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE", "PYTHON=FAILED")
    }

    @Test
    fun should_let_a_fetch_override_a_push_received_before_it_started() {
        model.refresh()
        model.pushed(listOf(status(Language.JAVA, PluginStateDto.DOWNLOADING)))
        model.refresh()

        fetches[1].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))

        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE")
    }

    @Test
    fun should_drop_an_older_fetch_completing_after_a_newer_one() {
        model.refresh()
        model.refresh()
        fetches[1].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))

        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.DOWNLOADING)))

        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE")
        assertThat(shown).hasSize(1)
    }

    @Test
    fun should_show_an_older_fetch_while_the_newer_one_is_still_in_flight() {
        model.refresh()
        model.refresh()
        model.pushed(listOf(status(Language.PYTHON, PluginStateDto.FAILED)))

        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.DOWNLOADING), status(Language.PYTHON, PluginStateDto.DOWNLOADING)))
        val shownFirst = model.statuses.describe()
        fetches[1].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE), status(Language.PYTHON, PluginStateDto.DOWNLOADING)))

        assertThat(shownFirst).containsExactly("JAVA=DOWNLOADING", "PYTHON=FAILED")
        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE", "PYTHON=FAILED")
    }

    @Test
    fun should_leave_the_statuses_untouched_when_a_fetch_fails() {
        model.refresh()
        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))
        model.refresh()
        val error = IllegalStateException("backend unavailable")

        fetches[1].completeExceptionally(error)

        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE")
        assertThat(shown).hasSize(1)
        assertThat(failures).hasSize(1)
        assertThat(failures[0]).hasRootCause(error)
    }

    @Test
    fun should_not_let_a_failed_fetch_hide_a_later_one() {
        model.refresh()
        model.refresh()
        fetches[1].completeExceptionally(IllegalStateException("backend unavailable"))

        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))

        assertThat(model.statuses.describe()).containsExactly("JAVA=ACTIVE")
    }

    @Test
    fun should_ignore_updates_once_disposed() {
        model.refresh()
        model.dispose()

        fetches[0].complete(listOf(status(Language.JAVA, PluginStateDto.ACTIVE)))
        model.pushed(listOf(status(Language.PYTHON, PluginStateDto.ACTIVE)))

        assertThat(model.statuses).isEmpty()
        assertThat(shown).isEmpty()
    }

    private fun List<PluginStatusDto>.describe() = map { "${it.language}=${it.state}" }

    private fun status(language: Language, state: PluginStateDto) = PluginStatusDto(language, language.name, state, null, null, null, null)
}
