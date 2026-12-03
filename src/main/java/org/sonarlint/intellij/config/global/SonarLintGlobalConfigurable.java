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
package org.sonarlint.intellij.config.global;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.ControlFlowException;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.components.JBTabbedPane;
import java.awt.BorderLayout;
import java.util.List;
import java.util.stream.Collectors;
import javax.annotation.CheckForNull;
import javax.annotation.Nullable;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ScrollPaneConstants;
import org.jetbrains.annotations.Nls;
import org.sonarlint.intellij.analysis.AnalysisSubmitter;
import org.sonarlint.intellij.config.global.credentials.CredentialsService;
import org.sonarlint.intellij.config.global.rules.RuleConfigurationPanel;
import org.sonarlint.intellij.core.BackendService;
import org.sonarlint.intellij.messages.GlobalConfigurationListener;
import org.sonarlint.intellij.telemetry.SonarLintTelemetry;

import static org.sonarlint.intellij.common.util.SonarLintUtils.getService;
import static org.sonarlint.intellij.config.Settings.getGlobalSettings;
import static org.sonarlint.intellij.util.ThreadUtilsKt.runOnPooledThread;

public class SonarLintGlobalConfigurable implements Configurable, Configurable.NoScroll {
  private static final int SETTINGS_TAB_INDEX = 0;
  private static final int ENABLED_LANGUAGES_TAB_INDEX = 1;
  private static final int FILE_EXCLUSIONS_TAB_INDEX = 2;
  private static final int RULES_TAB_INDEX = 3;
  private static final int ABOUT_TAB_INDEX = 4;
  private JPanel rootPanel;
  private ServerConnectionMgmtPanel connectionsPanel;
  private SonarLintGlobalOptionsPanel globalPanel;
  private EnabledLanguagesPanel enabledLanguagesPanel;
  private SonarLintAboutPanel about;
  private GlobalExclusionsPanel exclusions;
  private RuleConfigurationPanel rules;
  private JBTabbedPane tabs;

  @Nls
  @Override
  public String getDisplayName() {
    return "SonarQube for IDE";
  }

  @Nullable
  @Override
  public JComponent createComponent() {
    return getPanel();
  }

  @Override
  public boolean isModified() {
    var globalSettings = getGlobalSettings();
    var telemetry = getService(SonarLintTelemetry.class);
    return connectionsPanel.isModified(globalSettings) || globalPanel.isModified(globalSettings)
      || enabledLanguagesPanel.isModified(globalSettings)
      || about.isModified(telemetry) || exclusions.isModified(globalSettings) || rules.isModified(globalSettings);
  }

  @Override
  public void apply() throws ConfigurationException {
    var currentSettings = getGlobalSettings();
    var telemetry = getService(SonarLintTelemetry.class);
    final boolean exclusionsModified = exclusions.isModified(currentSettings);
    final boolean autoTriggerModified = globalPanel.isAutoTriggerModified(currentSettings);
    final boolean languagesModified = enabledLanguagesPanel.isModified(currentSettings);

    var newSettings = new SonarLintGlobalSettings(currentSettings);
    connectionsPanel.save(newSettings);
    globalPanel.save(newSettings);
    enabledLanguagesPanel.save(newSettings);
    about.save(telemetry);
    rules.save(newSettings);
    exclusions.save(newSettings);
    saveSettings(currentSettings, newSettings);

    ApplicationManager.getApplication().getMessageBus().syncPublisher(GlobalConfigurationListener.TOPIC)
      .applied(currentSettings, newSettings);

    // Force reload of the node version and rules in case the Node.js path has been changed
    connectionsPanel.markConnectionChangesApplied();
    reset();

    runOnPooledThread(() -> {
      if (exclusionsModified) {
        triggerAnalysis();
      }
      if (autoTriggerModified) {
        getService(BackendService.class).changeAutomaticAnalysisSetting(newSettings.isAutoTrigger());
      }
      if (languagesModified) {
        getService(BackendService.class).setEnabledLanguages(newSettings.getEnabledLanguagesForBackend());
      }
    });
  }

  static void saveSettings(SonarLintGlobalSettings currentSettings, SonarLintGlobalSettings newSettings) throws ConfigurationException {
    var remainingNames = newSettings.getServerConnections().stream().map(ServerConnection::getName).collect(Collectors.toSet());
    var removedConnections = currentSettings.getServerConnections().stream()
      .filter(connection -> !remainingNames.contains(connection.getName())).toList();
    var store = getService(SonarLintGlobalSettingsStore.class);
    var credentialsService = getService(CredentialsService.class);
    List<CredentialsService.CredentialSnapshot> snapshots = List.of();
    try {
      snapshots = credentialsService.snapshotCredentials(removedConnections);
      credentialsService.removeCredentials(removedConnections);
      store.save(newSettings);
    } catch (RuntimeException failure) {
      var rollbackSucceeded = true;
      try {
        restoreSettingsAndCredentials(currentSettings, snapshots, store, credentialsService);
      } catch (RuntimeException rollbackFailure) {
        rollbackSucceeded = false;
        Logger.getInstance(SonarLintGlobalConfigurable.class).warn("Could not restore connection settings and credentials", rollbackFailure);
        failure.addSuppressed(rollbackFailure);
      }
      if (failure instanceof ControlFlowException) {
        throw failure;
      }
      var message = rollbackSucceeded
        ? "Could not apply connection changes. Previous credentials were preserved. You can retry Apply."
        : "Could not apply connection changes or restore all settings and credentials. Check your connection settings and IDE password storage before retrying.";
      throw new ConfigurationException(message);
    }
  }

  private static void restoreSettingsAndCredentials(SonarLintGlobalSettings settings, List<CredentialsService.CredentialSnapshot> snapshots,
    SonarLintGlobalSettingsStore store, CredentialsService credentialsService) {
    credentialsService.restoreCredentials(snapshots);
    store.save(settings);
  }

  public static void triggerAnalysis() {
    var openProjects = ProjectManager.getInstance().getOpenProjects();
    for (var project : openProjects) {
      getService(project, AnalysisSubmitter.class).autoAnalyzeOpenFiles();
    }
  }

  @CheckForNull
  public List<ServerConnection> getCurrentConnections() {
    if (connectionsPanel != null) {
      return connectionsPanel.getConnections();
    }

    return null;
  }

  @Override
  public void reset() {
    if (connectionsPanel.hasUnappliedConnectionChanges()) {
      getService(BackendService.class).discardConnectionDrafts();
    }
    var globalSettings = getGlobalSettings();
    var telemetry = getService(SonarLintTelemetry.class);

    connectionsPanel.load(globalSettings);
    globalPanel.load(globalSettings);
    enabledLanguagesPanel.load(globalSettings);
    about.load(telemetry);
    rules.load(globalSettings);
    exclusions.load(globalSettings);
  }

  @Override
  public void disposeUIResources() {
    if (connectionsPanel != null && connectionsPanel.hasUnappliedConnectionChanges()) {
      getService(BackendService.class).discardConnectionDrafts();
    }
    if (rootPanel != null) {
      rootPanel.setVisible(false);
      rootPanel = null;
    }
    connectionsPanel = null;
    if (enabledLanguagesPanel != null) {
      enabledLanguagesPanel.dispose();
      enabledLanguagesPanel = null;
    }
    about = null;
    if (rules != null) {
      Disposer.dispose(rules);
      rules = null;
    }
  }

  private JPanel getPanel() {
    if (rootPanel == null) {
      about = new SonarLintAboutPanel();
      rules = new RuleConfigurationPanel();
      exclusions = new GlobalExclusionsPanel();
      globalPanel = new SonarLintGlobalOptionsPanel();
      enabledLanguagesPanel = new EnabledLanguagesPanel(this::selectSettingsTab);
      connectionsPanel = new ServerConnectionMgmtPanel();

      var settingsPanel = new JPanel(new BorderLayout());
      settingsPanel.add(globalPanel.getComponent(), BorderLayout.NORTH);
      settingsPanel.add(connectionsPanel.getComponent(), BorderLayout.CENTER);

      var settingsScrollPane = ScrollPaneFactory.createScrollPane(settingsPanel, true);
      settingsScrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
      settingsScrollPane.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);

      rootPanel = new JPanel(new BorderLayout());
      tabs = new JBTabbedPane();
      tabs.insertTab("Settings", null, settingsScrollPane, "Configure SonarQube for IDE for all projects", SETTINGS_TAB_INDEX);
      tabs.insertTab("Enabled Languages", null, enabledLanguagesPanel.getComponent(), "Choose which languages are analyzed in standalone mode", ENABLED_LANGUAGES_TAB_INDEX);
      tabs.insertTab("File Exclusions", null, exclusions.getComponent(), "Configure which files should be excluded from analysis", FILE_EXCLUSIONS_TAB_INDEX);
      tabs.insertTab("Rules", null, rules.getComponent(), "Choose which rules are enabled when not bound to SonarQube (Server, Cloud)", RULES_TAB_INDEX);
      tabs.insertTab("About", null, about.getComponent(), "About SonarQube for IDE", ABOUT_TAB_INDEX);
      rootPanel.add(tabs, BorderLayout.CENTER);
    }

    return rootPanel;
  }

  public void selectSettingsTab() {
    if (tabs != null) {
      tabs.setSelectedIndex(SETTINGS_TAB_INDEX);
    }
  }

  public void selectEnabledLanguagesTab() {
    getPanel();
    tabs.setSelectedIndex(ENABLED_LANGUAGES_TAB_INDEX);
  }

  public void selectRule(String ruleKey) {
    tabs.setSelectedIndex(RULES_TAB_INDEX);
    rules.selectRule(ruleKey);
  }
}
