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
package org.sonarlint.intellij.notifications

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.global.SonarLintGlobalConfigurable
import org.sonarlint.intellij.config.global.SonarLintGlobalSettings
import org.sonarlint.intellij.core.BackendService.Companion.isUsable
import org.sonarlint.intellij.core.LanguageEnablement
import org.sonarlint.intellij.messages.GlobalConfigurationListener
import org.sonarlint.intellij.ui.UiUtils.Companion.runOnUiThread
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

/**
 * Decides when to suggest enabling the languages detected by the backend, and keeps the suggestion shown in sync with the
 * languages the user enabled or dismissed meanwhile, in this project or elsewhere.
 *
 * Everything runs on the EDT, like the notification actions and the Settings apply: no lock is needed.
 */
@Service(Service.Level.PROJECT)
class LanguageSuggestionCoordinator(private val project: Project) : Disposable {

    private class Suggestion(val notification: Notification, val languages: Set<Language>)

    private var shown: Suggestion? = null

    init {
        ApplicationManager.getApplication().messageBus.connect(this)
            .subscribe(GlobalConfigurationListener.TOPIC, object : GlobalConfigurationListener.Adapter() {
                override fun applied(previousSettings: SonarLintGlobalSettings, newSettings: SonarLintGlobalSettings) {
                    refresh()
                }
            })
    }

    /**
     * Suggests enabling the [detected] languages, together with those of the suggestion still shown: the backend suggests
     * each language once per session, so a newer suggestion must keep listing them, or they would not be offered again
     * before a restart. Languages enabled or dismissed are left out.
     *
     * Nothing happens when [detected] has nothing new to offer, so the open suggestion is not popped up again, for
     * example when each module of a project detects the same language.
     */
    fun suggest(detected: Set<Language>) {
        val stillShown = shown?.languages ?: emptySet()
        val enabled = LanguageEnablement.current()
        val newlyDetected = detected.filterNot { isAnswered(it, enabled) || it in stillShown }
        if (newlyDetected.isEmpty()) {
            return
        }
        show(stillShown.filterNot { isAnswered(it, enabled) }.toSet() + newlyDetected)
    }

    /** Closes the suggestion shown when the project gets bound, as the languages then come from the connection. Callable from any thread. */
    fun reset() {
        runOnUiThread(project) { shown?.notification?.expire() }
    }

    /** Drops from the suggestion shown the languages enabled or dismissed since. */
    fun refresh() {
        val current = shown ?: return
        val enabled = LanguageEnablement.current()
        val remaining = current.languages.filterNot { isAnswered(it, enabled) }.toSet()
        if (remaining.size != current.languages.size) {
            current.notification.expire()
            if (remaining.isNotEmpty()) {
                show(remaining)
            }
        }
    }

    private fun isAnswered(language: Language, enabled: Set<Language>) =
        language in enabled || LanguageEnablement.isLanguageSuggestionDismissed(language)

    private fun show(languages: Set<Language>) {
        shown?.notification?.expire()
        val notification = SonarLintProjectNotifications.get(project).languageSuggestion(
            languages,
            NotificationAction.createSimpleExpiring("Enable") {
                LanguageEnablement.enable(languages)
                LanguageEnablement.dismissLanguageSuggestions(languages)
                refreshOpenProjects()
            },
            NotificationAction.create("Manage languages") { _, notification ->
                val configurable = SonarLintGlobalConfigurable()
                val settingsClosedWithOk = ShowSettingsUtil.getInstance().editConfigurable(project, configurable) {
                    configurable.selectEnabledLanguagesTab()
                }
                if (settingsClosedWithOk) {
                    notification.expire()
                }
            },
            NotificationAction.createSimpleExpiring("Don't ask again") {
                LanguageEnablement.dismissLanguageSuggestions(languages)
                refreshOpenProjects()
            }
        )
        val suggestion = Suggestion(notification, languages)
        notification.whenExpired {
            if (shown === suggestion) {
                shown = null
            }
        }
        shown = suggestion
    }

    /** The languages are answered for every project, not only the one the user clicked in. */
    private fun refreshOpenProjects() {
        ProjectManager.getInstance().openProjects.filter { isUsable(it) }.forEach { getService(it, LanguageSuggestionCoordinator::class.java).refresh() }
    }

    override fun dispose() {
        // The message bus connection is disposed with this service
    }
}
