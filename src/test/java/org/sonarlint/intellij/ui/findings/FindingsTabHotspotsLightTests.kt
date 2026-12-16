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
package org.sonarlint.intellij.ui.findings

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintUILightTests
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.finding.hotspot.HotspotsAvailability

class FindingsTabHotspotsLightTests : AbstractSonarLintUILightTests() {

    @Test
    fun should_hide_hotspots_in_standalone_mode() {
        awaitUntilAsserted {
            assertThat(mainToolWindow.findings.hotspotsSummaryFilter.isVisible).isFalse()
        }
    }

    @Test
    fun should_show_hotspots_only_while_they_are_available() {
        awaitUntilAsserted {
            assertThat(mainToolWindow.findings.hotspotsSummaryFilter.isVisible).isFalse()
        }
        val availability = getService(project, HotspotsAvailability::class.java)
        try {
            // a scope the backend does not know, so that it cannot tell otherwise during the test; removing it is what the module removal does
            availability.setAvailable(OTHER_SCOPE_ID, true)

            awaitUntilAsserted {
                assertThat(mainToolWindow.findings.hotspotsSummaryFilter.isVisible).isTrue()
            }
        } finally {
            availability.removeScope(OTHER_SCOPE_ID)
        }

        awaitUntilAsserted {
            assertThat(mainToolWindow.findings.hotspotsSummaryFilter.isVisible).isFalse()
        }
    }

    private companion object {
        const val OTHER_SCOPE_ID = "other-scope"
    }
}
