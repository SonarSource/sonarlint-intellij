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
package org.sonarlint.intellij.finding.hotspot

import com.intellij.openapi.project.Project
import com.intellij.util.messages.MessageBus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.sonarlint.intellij.messages.HOTSPOTS_AVAILABILITY_TOPIC
import org.sonarlint.intellij.messages.HotspotsAvailabilityListener

class HotspotsAvailabilityTests {

    private val listener = mock(HotspotsAvailabilityListener::class.java)
    private lateinit var project: Project
    private lateinit var availability: HotspotsAvailability

    @BeforeEach
    fun prepare() {
        val messageBus = mock(MessageBus::class.java)
        whenever(messageBus.syncPublisher(HOTSPOTS_AVAILABILITY_TOPIC)).thenReturn(listener)
        project = mock(Project::class.java)
        whenever(project.messageBus).thenReturn(messageBus)
        availability = HotspotsAvailability(project)
    }

    @Test
    fun should_be_available_until_told_otherwise() {
        assertThat(availability.isAvailable()).isTrue()
    }

    @Test
    fun should_not_be_available_when_no_scope_can_have_hotspots() {
        availability.setAvailable("project", false)
        availability.setAvailable("module", false)

        assertThat(availability.isAvailable()).isFalse()
        verify(listener).hotspotsAvailabilityChanged(false)
    }

    @Test
    fun should_be_available_when_one_scope_can_have_hotspots() {
        availability.setAvailable("project", false)
        availability.setAvailable("module", true)

        assertThat(availability.isAvailable()).isTrue()
        verify(listener).hotspotsAvailabilityChanged(true)
    }

    @Test
    fun should_tell_again_when_the_last_scope_with_hotspots_loses_them() {
        availability.setAvailable("project", true)
        availability.setAvailable("project", false)

        assertThat(availability.isAvailable()).isFalse()
        verify(listener).hotspotsAvailabilityChanged(false)
    }

    @Test
    fun should_not_tell_when_the_availability_of_the_project_does_not_change() {
        availability.setAvailable("project", true)
        availability.setAvailable("module", true)

        verifyNoInteractions(listener)
    }

    @Test
    fun should_forget_a_removed_scope() {
        availability.setAvailable("project", false)
        availability.setAvailable("module", true)

        availability.removeScope("module")

        assertThat(availability.isAvailable()).isFalse()
        val inOrder = inOrder(listener)
        inOrder.verify(listener).hotspotsAvailabilityChanged(false)
        inOrder.verify(listener).hotspotsAvailabilityChanged(true)
        inOrder.verify(listener).hotspotsAvailabilityChanged(false)
    }

    @Test
    fun should_not_tell_when_removing_a_scope_does_not_change_the_availability() {
        availability.setAvailable("project", true)
        availability.setAvailable("module", false)

        availability.removeScope("module")
        availability.removeScope("unknown")

        verifyNoInteractions(listener)
    }

    @Test
    fun should_be_available_again_when_cleared() {
        availability.setAvailable("project", false)

        availability.clear()

        assertThat(availability.isAvailable()).isTrue()
        assertThat(availability.isAvailable("project")).isTrue()
        verify(listener).hotspotsAvailabilityChanged(true)
    }

    @Test
    fun should_not_tell_a_disposed_project() {
        availability.setAvailable("project", false)
        whenever(project.isDisposed).thenReturn(true)

        availability.clear()

        assertThat(availability.isAvailable()).isTrue()
        verify(listener, never()).hotspotsAvailabilityChanged(true)
    }

    @Test
    fun should_tell_the_availability_of_a_scope() {
        availability.setAvailable("project", false)
        availability.setAvailable("module", true)

        assertThat(availability.isAvailable("project")).isFalse()
        assertThat(availability.isAvailable("module")).isTrue()
        assertThat(availability.isAvailable("unknown")).isTrue()
    }

    @Test
    fun should_follow_the_project_for_a_scope_the_backend_did_not_tell_about() {
        availability.setAvailable("project", false)

        assertThat(availability.isAvailable("unknown")).isFalse()
    }

}
