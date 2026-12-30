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
package org.sonarlint.intellij.ui;

import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.openapi.wm.ToolWindowType;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentManager;
import com.intellij.ui.content.ContentManagerEvent;
import com.intellij.ui.content.ContentManagerListener;
import org.sonarlint.intellij.actions.ToolWindowVerboseModeAction;
import org.sonarlint.intellij.ai.AiIntegrationsController;
import org.sonarlint.intellij.ai.AiIntegrationsPanel;
import org.sonarlint.intellij.ui.currentfile.FindingsPanel;
import org.sonarlint.intellij.ui.report.ReportPanel;

import static org.sonarlint.intellij.ui.ToolWindowConstants.AI_INTEGRATIONS_TAB_TITLE;
import static org.sonarlint.intellij.ui.ToolWindowConstants.HELP_AND_FEEDBACK_TAB_TITLE;
import static org.sonarlint.intellij.ui.ToolWindowConstants.LOG_TAB_TITLE;
import static org.sonarlint.intellij.ui.UiUtils.runOnUiThread;

/**
 * Factory of SonarQube for IDE tool window.
 * Nothing can be injected as it runs in the root pico container.
 */
public class SonarLintToolWindowFactory implements ToolWindowFactory, DumbAware {

  @Override
  public void createToolWindowContent(Project project, final ToolWindow toolWindow) {
    runOnUiThread(project, () -> {
      configureAdditionalGearActions(toolWindow);
      var contentManager = toolWindow.getContentManager();
      contentManager.addContentManagerListener(new ContentManagerListener() {
        @Override
        public void selectionChanged(ContentManagerEvent event) {
          if (event.getOperation() == ContentManagerEvent.ContentOperation.add && event.getContent().getComponent() instanceof ReportPanel report) {
            report.refreshIfNeeded();
          }
        }
      });
      var findingsPanel = new FindingsPanel(project);
      var findingsContent = addCurrentFileTab(findingsPanel, contentManager);
      addAiIntegrationsTab(project, contentManager);
      addLogTab(project, toolWindow);
      addHelpAndFeedbackTab(project, toolWindow);
      contentManager.setSelectedContent(findingsContent);
      toolWindow.setType(ToolWindowType.DOCKED, null);
    });
  }

  private static void configureAdditionalGearActions(ToolWindow toolWindow) {
    var gearActions = new DefaultActionGroup();
    gearActions.add(new ToolWindowVerboseModeAction());
    toolWindow.setAdditionalGearActions(gearActions);
  }

  private static Content addCurrentFileTab(FindingsPanel findingsPanel, ContentManager contentManager) {
    var content = contentManager.getFactory()
      .createContent(
        findingsPanel,
        ToolWindowConstants.FINDINGS_TAB_TITLE,
        false);
    content.setDisposer(findingsPanel);
    content.setCloseable(false);
    contentManager.addDataProvider(findingsPanel);
    contentManager.addContent(content);
    return content;
  }

  private static void addAiIntegrationsTab(Project project, ContentManager contentManager) {
    var panel = new AiIntegrationsPanel();
    var controller = new AiIntegrationsController(project, panel);
    var content = contentManager.getFactory().createContent(panel, AI_INTEGRATIONS_TAB_TITLE, false);
    content.setDisposer(controller);
    content.setCloseable(false);
    contentManager.addContent(content);
    var selectionListener = new ContentManagerListener() {
      @Override
      public void selectionChanged(ContentManagerEvent event) {
        if (event.getContent() == content && event.getOperation() == ContentManagerEvent.ContentOperation.add) {
          controller.loadInitially();
        }
      }
    };
    contentManager.addContentManagerListener(selectionListener);
    Disposer.register(controller, () -> contentManager.removeContentManagerListener(selectionListener));
  }

  private static void addLogTab(Project project, ToolWindow toolWindow) {
    var logPanel = new SonarLintLogPanel(project);
    var logContent = toolWindow.getContentManager().getFactory()
      .createContent(
        logPanel,
        LOG_TAB_TITLE,
        false);
    logContent.setDisposer(logPanel);
    logContent.setCloseable(false);
    toolWindow.getContentManager().addContent(logContent);
  }

  private static void addHelpAndFeedbackTab(Project project, ToolWindow toolWindow) {
    var helpContent = toolWindow.getContentManager().getFactory()
      .createContent(
        new SonarLintHelpAndFeedbackPanel(project),
        HELP_AND_FEEDBACK_TAB_TITLE,
        false);
    helpContent.setCloseable(false);
    toolWindow.getContentManager().addContent(helpContent);
  }

}
