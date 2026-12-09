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
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import java.util.Arrays
import java.util.concurrent.atomic.AtomicBoolean
import java.util.stream.Stream
import org.sonarlint.intellij.actions.OpenInBrowserAction
import org.sonarlint.intellij.actions.OpenTrackedLinkAction
import org.sonarlint.intellij.actions.ShareConfigurationAction
import org.sonarlint.intellij.actions.ShowLogAction
import org.sonarlint.intellij.common.util.SonarLintUtils
import org.sonarlint.intellij.config.Settings
import org.sonarlint.intellij.config.global.ServerConnection
import org.sonarlint.intellij.core.LanguageEnablement
import org.sonarlint.intellij.documentation.SonarLintDocumentation.Intellij.CONNECTED_MODE_BENEFITS_LINK
import org.sonarlint.intellij.documentation.SonarLintDocumentation.Intellij.CONNECTED_MODE_LINK
import org.sonarlint.intellij.notifications.binding.BindProjectAction
import org.sonarlint.intellij.notifications.binding.BindingSuggestion
import org.sonarlint.intellij.notifications.binding.ChooseBindingSuggestionAction
import org.sonarlint.intellij.notifications.binding.DisableBindingSuggestionsAction
import org.sonarlint.intellij.promotion.DontAskAgainAction
import org.sonarlint.intellij.promotion.UtmParameters
import org.sonarlint.intellij.telemetry.LinkTelemetry
import org.sonarlint.intellij.ui.icons.SonarLintIcons
import org.sonarlint.intellij.util.GlobalLogOutput
import org.sonarsource.sonarlint.core.client.utils.ClientLogOutput
import org.sonarsource.sonarlint.core.rpc.protocol.client.smartnotification.ShowSmartNotificationParams
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language


@Service(Service.Level.PROJECT)
class SonarLintProjectNotifications(private val myProject: Project) {

    companion object {
        private const val TITLE_SONARLINT_INVALID_BINDING = "<b>SonarQube for IDE - Invalid binding</b>"
        private const val TITLE_SONARLINT_SUGGESTIONS = "<b>SonarQube for IDE suggestions</b>"

        fun get(project: Project): SonarLintProjectNotifications {
            return SonarLintUtils.getService(project, SonarLintProjectNotifications::class.java)
        }

        fun projectLessNotification(title: String?, message: String, type: NotificationType, vararg actions: AnAction): Notification {
            return NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE").createNotification(
                title ?: "",
                message,
                type
            ).apply {
                isImportant = type != NotificationType.INFORMATION
                icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
                actions.forEach { addAction(it) }
                notify(null)
            }
        }
    }

    private val inContextPromotionGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: In Context Promotions")
    private val bindingProblemGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: Server Binding Errors")
    private val serverNotificationsGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: Server Notifications")
    private val bindingSuggestionGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: Binding Suggestions")
    private val languageSuggestionGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: Language Suggestions")
    private val openInIdeGroup: NotificationGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: Open in IDE")
    private val secretDetectionGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: Secrets detection")
    private val analyzerRequirementGroup =
        NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE: Analyzer Requirement")
    private val sonarlintGroup = NotificationGroupManager.getInstance().getNotificationGroup("SonarQube for IDE")

    private var storageErrorNotificationShown = AtomicBoolean(false)
    private var lastBindingSuggestion: Notification? = null
    private var lastLanguageSuggestion: Notification? = null
    private var lastSuggestedLanguages: Set<Language> = emptySet()
    private var currentOpenFindingNotification: Notification? = null

    fun reset() {
        storageErrorNotificationShown.set(false)
    }

    fun notifyProjectBindingInvalidAndUnbound() {
        if (storageErrorNotificationShown.getAndSet(true)) {
            return
        }
        bindingProblemGroup.createNotification(
            TITLE_SONARLINT_INVALID_BINDING,
            "Project binding is invalid and has been removed, the connection has probably been deleted previously.",
            NotificationType.WARNING
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            addAction(OpenProjectSettingsAction(myProject))
            isImportant = true
            notify(myProject)
        }
    }

    fun notifyLanguagePromotion(content: String, utmParameters: UtmParameters) {
        inContextPromotionGroup.createNotification(
            TITLE_SONARLINT_SUGGESTIONS,
            content,
            NotificationType.INFORMATION
        ).apply {
            addAction(OpenTrackedLinkAction("Try SonarQube Cloud for free", LinkTelemetry.SONARCLOUD_FREE_SIGNUP_PAGE,
                utmParameters))
            addAction(OpenTrackedLinkAction("Download SonarQube Server", LinkTelemetry.SONARQUBE_EDITIONS_DOWNLOADS))
            addAction(OpenInBrowserAction("Learn more", null, CONNECTED_MODE_BENEFITS_LINK))
            addAction(DontAskAgainAction())
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            notify(myProject)
        }
    }

    fun suggestBindingOptions(suggestedBindings: List<BindingSuggestion>) {
        if (suggestedBindings.size == 1) {
            val suggestedBinding = suggestedBindings[0]
            notifyBindingSuggestions(
                "Bind this project to '${suggestedBinding.projectName}' on '${suggestedBinding.connectionId}'?",
                BindProjectAction(suggestedBinding, suggestedBinding.origin), OpenProjectSettingsAction(myProject, "Select another one")
            )
        } else {
            notifyBindingSuggestions(
                "Bind this project to SonarQube (Server, Cloud)?",
                if (suggestedBindings.isEmpty()) OpenProjectSettingsAction(
                    myProject,
                    "Configure binding"
                ) else ChooseBindingSuggestionAction(suggestedBindings)
            )
        }
    }

    private fun notifyBindingSuggestions(message: String, vararg mainActions: AnAction) {
        expireCurrentBindingSuggestionIfNeeded()
        lastBindingSuggestion = bindingSuggestionGroup.createNotification(
            TITLE_SONARLINT_SUGGESTIONS,
            message,
            NotificationType.INFORMATION
        ).apply {
            Arrays.stream(mainActions).forEach { action: AnAction -> addAction(action) }
            addAction(OpenInBrowserAction("Learn more", null, CONNECTED_MODE_LINK))
            addAction(DisableBindingSuggestionsAction())
            collapseDirection = Notification.CollapseActionsDirection.KEEP_LEFTMOST
            isImportant = true
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            notify(myProject)
        }
    }

    fun notifyUnableToOpenFinding(message: String, vararg mainActions: AnAction) {
        expireCurrentFindingNotificationIfNeeded()
        currentOpenFindingNotification = openInIdeGroup.createNotification(
            "",
            message,
            NotificationType.INFORMATION
        ).apply {
            Arrays.stream(mainActions).forEach { action: AnAction -> addAction(action) }
            isImportant = true
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            notify(myProject)
        }
    }

    fun expireCurrentFindingNotificationIfNeeded() {
        if (currentOpenFindingNotification != null) {
            currentOpenFindingNotification!!.expire()
            currentOpenFindingNotification = null
        }
    }

    private fun expireCurrentBindingSuggestionIfNeeded() {
        lastBindingSuggestion?.expire()
        lastBindingSuggestion = null
    }

    fun handle(smartNotificationParams: ShowSmartNotificationParams) {
        val connection = Settings.getGlobalSettings().getServerConnectionByName(smartNotificationParams.connectionId)
        if (connection.isEmpty) {
            GlobalLogOutput.get().log("Connection ID of smart notification should not be null", ClientLogOutput.Level.WARN)
            return
        }
        val isSonarCloud = connection.map { obj: ServerConnection -> obj.isSonarCloud }.orElse(false)

        val label = if (isSonarCloud) "SonarQube Cloud" else "SonarQube Server"
        serverNotificationsGroup.createNotification(
            "<b>$label Notification</b>",
            smartNotificationParams.text,
            NotificationType.INFORMATION
        ).apply {
            icon = if (isSonarCloud) {
                SonarLintIcons.ICON_SONARQUBE_CLOUD_16
            } else {
                SonarLintIcons.ICON_SONARQUBE_SERVER_16
            }
            isImportant = true
            addAction(OpenInServerAction(label, smartNotificationParams.link, smartNotificationParams.category))
            addAction(ConfigureNotificationsAction(connection.get().name, myProject))
            notify(myProject)
        }
    }

    fun displaySuccessfulNotification(content: String, group: NotificationGroup) {
        group.createNotification(
            "",
            content,
            NotificationType.INFORMATION
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            isImportant = true
            notify(myProject)
        }
    }

    fun displayErrorNotification(content: String, group: NotificationGroup) {
        displayErrorNotification("", content, group)
    }

    fun displayErrorNotification(title: String, content: String, group: NotificationGroup) {
        group.createNotification(
            title, content, NotificationType.ERROR
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            isImportant = true
            addAction(ShowLogAction())
            notify(myProject)
        }
    }

    fun displayWarningNotification(content: String, group: NotificationGroup) {
        group.createNotification(
            "", content, NotificationType.WARNING
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            isImportant = true
            addAction(ShowLogAction())
            notify(myProject)
        }
    }

    fun sendNotification() {
        secretDetectionGroup.createNotification(
            "SonarQube for IDE: secret(s) detected",
            "SonarQube for IDE detected some secrets in one of the open files. " +
                "We strongly advise you to review those secrets and ensure they are not committed into repositories. " +
                "Please refer to the SonarQube for IDE tool window for more information.",
            NotificationType.WARNING
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            isImportant = true
            notify(myProject)
        }
    }

    fun createNotificationOnce(title: String, content: String, vararg actions: NotificationAction) {
        analyzerRequirementGroup.createNotification(
            title,
            content,
            NotificationType.WARNING
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            isImportant = true
            Stream.of(*actions).forEach(this::addAction)
            notify(myProject)
        }
    }

    fun showOneTimeBalloon(message: String, doNotShowAgainId: String, action: AnAction?) {
        sonarlintGroup.createNotification(
            "",
            message,
            NotificationType.WARNING
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            action?.let { addAction(it) }
            addAction(DontShowAgainAction(doNotShowAgainId))
            notify(myProject)
        }
    }

    fun showSharedConfigurationNotification(title: String, message: String, doNotShowAgainId: String) {
        expireCurrentBindingSuggestionIfNeeded()
        sonarlintGroup.createNotification(
            title,
            message,
            NotificationType.WARNING
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            addAction(ShareConfigurationAction("Share configuration"))
            addAction(DontShowAgainAction(doNotShowAgainId))
            notify(myProject)
        }
    }

    fun showAutoSharedConfigurationNotification(title: String, message: String, doNotShowAgainId: String, action: AnAction?) {
        expireCurrentBindingSuggestionIfNeeded()
        sonarlintGroup.createNotification(
            title,
            message,
            NotificationType.INFORMATION
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            action?.let { addAction(it) }
            addAction(DontShowAgainAction(doNotShowAgainId))
            notify(myProject)
        }
    }

    /**
     * Suggests enabling [detected] languages, together with those of the suggestion still shown: the backend suggests
     * each language once per session, so a newer suggestion must keep listing them, or they would not be offered again
     * before a restart. Languages enabled or dismissed since are left out.
     */
    fun suggestEnablingLanguages(detected: Set<Language>) {
        val stillShown = if (lastLanguageSuggestion?.isExpired == false) lastSuggestedLanguages else emptySet()
        val enabled = LanguageEnablement.current()
        val globalSettings = Settings.getGlobalSettings()
        val pending = (stillShown + detected).filterNot { it in enabled || globalSettings.isLanguageSuggestionDismissed(it) }.toSet()
        if (pending.isEmpty()) {
            return
        }
        lastLanguageSuggestion?.expire()
        lastSuggestedLanguages = pending
        lastLanguageSuggestion = languageSuggestionGroup.createNotification(
            languageSuggestionTitle(pending),
            languageSuggestionMessage(pending),
            NotificationType.INFORMATION
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            isImportant = true
            addAction(NotificationAction.createSimpleExpiring("Enable") {
                LanguageEnablement.setEnabled(pending, true)
                Settings.getGlobalSettings().dismissLanguageSuggestions(pending)
            })
            addAction(OpenEnabledLanguagesSettingsAction(myProject))
            addAction(NotificationAction.createSimpleExpiring("Don't ask again") {
                Settings.getGlobalSettings().dismissLanguageSuggestions(pending)
            })
            notify(myProject)
        }
    }

    fun simpleNotification(title: String?, message: String, type: NotificationType, vararg actions: AnAction) {
        sonarlintGroup.createNotification(
            title ?: "",
            message,
            type
        ).apply {
            icon = SonarLintIcons.SONARQUBE_FOR_INTELLIJ
            Stream.of(*actions).forEach(this::addAction)
            notify(myProject)
        }
    }

}

private fun languageSuggestionTitle(languages: Set<Language>): String {
    val languageWord = if (languages.size == 1) "language" else "languages"
    return "SonarQube for IDE - $languageWord detected"
}

private fun languageSuggestionMessage(languages: Set<Language>): String {
    val names = languages.map { displayName(it) }.sorted()
    val detected = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
    val languageWord = if (names.size == 1) "this language" else "these languages"
    return "We detected the usage of $detected. Would you like to enable $languageWord for analysis?"
}

/** Name shown to users, for example "C++" for [Language.CPP]. */
private fun displayName(language: Language): String =
    org.sonarsource.sonarlint.core.client.utils.Language.fromDto(language).label
