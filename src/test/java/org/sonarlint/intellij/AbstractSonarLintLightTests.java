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
package org.sonarlint.intellij;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.lookup.LookupManager;
import com.intellij.codeInsight.template.TemplateManager;
import com.intellij.ide.GeneratedSourceFileChangeTracker;
import com.intellij.ide.bookmark.BookmarksManager;
import com.intellij.ide.favoritesTreeView.FavoritesManager;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.notification.impl.NotificationsToolWindowFactory;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vcs.annotate.AnnotationsPreloader;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.serviceContainer.ComponentManagerImpl;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.io.file.PathUtils;
import org.awaitility.Awaitility;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.sonarlint.intellij.analysis.AnalysisReadinessCache;
import org.sonarlint.intellij.analysis.AnalysisStatus;
import org.sonarlint.intellij.analysis.RunningAnalysesTracker;
import org.sonarlint.intellij.common.ui.SonarLintConsole;
import org.sonarlint.intellij.config.Settings;
import org.sonarlint.intellij.config.global.ServerConnection;
import org.sonarlint.intellij.config.global.SonarLintGlobalSettings;
import org.sonarlint.intellij.config.global.credentials.CredentialsService;
import org.sonarlint.intellij.config.module.SonarLintModuleSettings;
import org.sonarlint.intellij.config.project.SonarLintProjectSettings;
import org.sonarlint.intellij.core.BackendService;
import org.sonarlint.intellij.core.LanguageEnablement;
import org.sonarlint.intellij.fixtures.AbstractLightTests;
import org.sonarlint.intellij.messages.ProjectConfigurationListener;
import org.sonarlint.intellij.ui.SonarLintConsoleTestImpl;
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto;
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto;
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language;

import static com.intellij.notification.NotificationsManager.getNotificationsManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarlint.intellij.common.util.SonarLintUtils.getService;
import static org.sonarlint.intellij.config.Settings.getSettingsFor;

public abstract class AbstractSonarLintLightTests extends AbstractLightTests {

  private Disposable disposable;
  private BackendService realBackendService;
  protected static final Path storageRoot = Paths.get(PathManager.getSystemPath()).resolve("sonarlint").resolve("storage");
  private final List<Notification> deliveredProjectNotifications = new CopyOnWriteArrayList<>();

  public @NotNull Disposable getApplicationLevelDisposable() {
    return getService(AnchorApplicationService.class);
  }

  @Override
  protected void initializeProjectLifetimeServices() {
    super.initializeProjectLifetimeServices();
    // These platform services attach project-owned listeners when the first editor is used.
    AutoPopupController.getInstance(getProject());
    LookupManager.getInstance(getProject());
    TemplateManager.getInstance(getProject());
    BookmarksManager.getInstance(getProject());
    warmFavoritesManager();
    GeneratedSourceFileChangeTracker.getInstance(getProject());
    getProject().getService(AnnotationsPreloader.class);
    // The Action Center keeps one notification model for the lifetime of the reused project.
    var notification = new Notification("System Messages", "", NotificationType.INFORMATION);
    NotificationsToolWindowFactory.Companion.addNotification(getProject(), notification);
    notification.expire();
  }

  // Opening an editor still creates this for-removal service. Warm it before the leak baseline.
  @SuppressWarnings("java:S5738")
  private void warmFavoritesManager() {
    FavoritesManager.getInstance(getProject());
  }

  @Override
  protected final String getTestDataPath() {
    return Paths.get("src/test/testData/" + this.getClass().getSimpleName()).toAbsolutePath().toString();
  }

  @BeforeAll
  static void clearStorageRoot() {
    if (Files.exists(storageRoot)) {
      try {
        PathUtils.deleteDirectory(storageRoot);
      } catch (IOException e) {
        // Ignore, this is just a cleanup
      }
    }
  }

  @BeforeEach
  final void beforeEach() {
    // Before the backend caches a base directory for this project.
    analysisSourceRoot();
    disposable = Disposer.newDisposable(getTestRootDisposable(), "SonarLint light test scratch");
    getProject().getMessageBus().connect(disposable).subscribe(Notifications.TOPIC, new Notifications() {
      @Override
      public void notify(@NotNull Notification notification) {
        deliveredProjectNotifications.add(notification);
      }
    });
    realBackendService = getService(BackendService.class);
    getGlobalSettings().setRules(Collections.emptyList());
    getGlobalSettings().setServerConnections(Collections.emptyList());
    getGlobalSettings().setFocusOnNewCode(false);
    // The backend suggests enabling languages asynchronously when a test opens a file, and that notification can arrive
    // after teardown expired the others. Tests covering suggestions clear this list themselves.
    getGlobalSettings().setDismissedLanguageSuggestions(Collections.emptyList());
    getGlobalSettings().dismissLanguageSuggestions(EnumSet.allOf(Language.class));
    setGlobalLevelExclusions(Collections.emptyList());
    getProjectSettings().setConnectionName(null);
    getProjectSettings().setProjectKey(null);
    getProjectSettings().setBindingEnabled(false);
    getProjectSettings().setBindingSuggestionsEnabled(true);
    getProjectSettings().setVerboseEnabled(true);
    setProjectLevelExclusions(Collections.emptyList());
    getModuleSettings().clearBindingOverride();
    realBackendService.connectionsUpdated(Collections.emptyList());
    realBackendService.projectOpened(getProject());
    realBackendService.modulesAdded(getProject(), List.of(getModule()));
    PropertiesComponent.getInstance().unsetValue("SonarLint.lastPromotionNotificationDate");
  }

  @RegisterExtension
  AfterTestExecutionCallback afterTestExecutionCallback = context -> {
    Optional<Throwable> exception = context.getExecutionException();
    var console = getConsole();
    if (console instanceof SonarLintConsoleTestImpl testConsole && exception.isPresent()) {
      var testName = context.getDisplayName();
      System.out.println("Test '" + testName + "' failed. Logs:");
      testConsole.flushTo(System.out);
      System.out.println("End of logs for test '" + testName + "'");
    } else {
      console.clear();
    }
  };

  @AfterEach
  final void afterEach() {
    // Connections are removed before the next test, their saved credentials would stay
    var credentialsService = getService(CredentialsService.class);
    var connections = List.copyOf(getGlobalSettings().getServerConnections());
    if (!connections.isEmpty()) {
      runFixtureIo(() -> {
        connections.forEach(credentialsService::eraseCredentials);
        return null;
      });
    }
    TestDialogManager.setTestDialog(TestDialog.DEFAULT);
    deliveredProjectNotifications.forEach(Notification::expire);
    if (!getProject().isDisposed()) {
      clearNotifications();
    }
    realBackendService.projectClosed(getProject());
    if (!getProject().isDisposed()) {
      getService(getProject(), RunningAnalysesTracker.class).cancelAll();
      AnalysisStatus.get(getProject()).stopRun();
    }
    Disposer.dispose(disposable);
    resetEnabledLanguages();
    cleanSharedAnalysisSourceRoot();
  }

  /** Back to the languages enabled by default, in the settings and on the backend, so a selection never leaks to the next test. */
  private void resetEnabledLanguages() {
    if (getGlobalSettings().getEnabledLanguageNames() != null) {
      getGlobalSettings().setEnabledLanguageNames(null);
      realBackendService.setStandaloneEnabledLanguages(LanguageEnablement.INSTANCE.current());
    }
  }

  /** Empties the shared source root, but keeps the directory: the backend caches it as the base directory. */
  private void cleanSharedAnalysisSourceRoot() {
    if (sharedAnalysisSourceRoot == null) {
      return;
    }
    var root = sharedAnalysisSourceRoot;
    runFixtureIo(() -> {
      try (var children = Files.list(root)) {
        for (var child : children.toList()) {
          PathUtils.delete(child);
        }
      }
      LocalFileSystem.getInstance().refreshNioFiles(List.of(root), false, true, null);
      return null;
    });
  }

  protected void clearNotifications() {
    var mgr = getNotificationsManager();
    Stream.of(mgr.getNotificationsOfType(Notification.class, getProject()))
      .forEach(Notification::expire);
  }

  /**
   * Starts recording the notifications published on the application message bus until the end of the test, whether
   * they expire or not. Call it before the action that notifies.
   *
   * @return a live view of the notifications recorded so far, oldest first
   */
  protected List<Notification> recordNotifications() {
    var recorded = new CopyOnWriteArrayList<Notification>();
    ApplicationManager.getApplication().getMessageBus().connect(disposable).subscribe(Notifications.TOPIC, new Notifications() {
      @Override
      public void notify(@NotNull Notification notification) {
        recorded.add(notification);
      }
    });
    return Collections.unmodifiableList(recorded);
  }

  protected List<Notification> getProjectNotifications() {
    return List.of(getNotificationsManager().getNotificationsOfType(Notification.class, getProject()));
  }

  protected <T> void replaceApplicationService(Class<T> clazz, T newInstance) {
    ((ComponentManagerImpl) ApplicationManager.getApplication()).replaceServiceInstance(clazz, newInstance, disposable);
  }

  protected <T> void replaceProjectService(Class<T> clazz, T newInstance) {
    ((ComponentManagerImpl) getProject()).replaceServiceInstance(clazz, newInstance, disposable);
  }

  protected <T> void replaceModuleService(Class<T> clazz, T newInstance) {
    ((ComponentManagerImpl) getModule()).replaceServiceInstance(clazz, newInstance, disposable);
  }

  protected SonarLintGlobalSettings getGlobalSettings() {
    return Settings.getGlobalSettings();
  }

  protected SonarLintProjectSettings getProjectSettings() {
    return getSettingsFor(getProject());
  }

  protected SonarLintModuleSettings getModuleSettings() {
    return getSettingsFor(getModule());
  }

  protected SonarLintConsole getConsole() {
    return getService(getProject(), SonarLintConsole.class);
  }

  protected VirtualFile createTestFile(String fileName, String text) {
    return createTestPsiFile(fileName, text).getVirtualFile();
  }

  protected VirtualFile createAndOpenTestVirtualFile(String fileName, String text) {
    var file = createTestFile(fileName, text);
    FileEditorManager.getInstance(getProject()).openFile(file, false);
    return file;
  }

  protected PsiFile createAndOpenTestPsiFile(String fileName, String text) {
    var file = createTestPsiFile(fileName, text);
    FileEditorManager.getInstance(getProject()).openFile(file.getVirtualFile(), false);
    return file;
  }

  /**
   * One real directory for every test in this JVM. The backend caches the first base directory per project,
   * and deleting it makes later analysis open a path that no longer exists.
   */
  private static Path sharedAnalysisSourceRoot;

  protected PsiFile createTestPsiFile(String fileName, String text) {
    var tempDir = analysisSourceRoot();
    var file = tempDir.resolve(fileName);
    var project = getProject();
    return runFixtureIo(() -> {
      Files.createDirectories(file.getParent());
      var fileSystem = LocalFileSystem.getInstance();
      Files.writeString(file, text);
      var virtualFile = fileSystem.refreshAndFindFileByNioFile(file);
      if (virtualFile == null) {
        var parent = Objects.requireNonNull(fileSystem.refreshAndFindFileByNioFile(file.getParent()));
        parent.refresh(false, false);
        virtualFile = parent.findChild(file.getFileName().toString());
      }
      var refreshedFile = Objects.requireNonNull(virtualFile, "Test file not found after refresh: " + file);
      return ReadAction.compute(() -> PsiManager.getInstance(project).findFile(refreshedFile));
    });
  }

  protected Path analysisSourceRoot() {
    if (sharedAnalysisSourceRoot == null) {
      sharedAnalysisSourceRoot = runFixtureIo(() -> Files.createTempDirectory("sonarlint-light-test-src"));
    }
    var sourceRoot = sharedAnalysisSourceRoot;
    var virtualDir = runFixtureIo(() -> LocalFileSystem.getInstance().refreshAndFindFileByNioFile(sourceRoot));
    WriteAction.runAndWait(() -> ModuleRootModificationUtil.updateModel(getModule(), model -> {
      for (var entry : model.getContentEntries()) {
        var file = entry.getFile();
        if (file != null && sourceRoot.equals(Paths.get(file.getPath()))) {
          return;
        }
      }
      if (virtualDir != null) {
        model.addContentEntry(virtualDir).addSourceFolder(virtualDir, false);
      }
    }));
    return sourceRoot;
  }

  protected void waitUntilAnalysisReady() {
    Awaitility.await().atMost(30, TimeUnit.SECONDS).untilAsserted(() -> {
      var readiness = getService(getProject(), AnalysisReadinessCache.class);
      assertThat(readiness.isModuleReady(getModule())).isTrue();
      assertThat(readiness.isProjectReady()).isTrue();
    });
  }

  /**
   * Turns languages on through the production selection API and waits until the backend has loaded them and analysis is ready.
   * Only the default languages are enabled otherwise. The selection is reset after each test.
   */
  protected void enableLanguagesForAnalysis(Set<Language> languages) {
    LanguageEnablement.INSTANCE.enable(languages);
    Awaitility.await().atMost(60, TimeUnit.SECONDS).untilAsserted(() -> {
      var statuses = getService(BackendService.class).getStandalonePluginStatuses().get(20, TimeUnit.SECONDS);
      var stateByLanguage = statuses.getPluginStatuses().stream()
        .collect(Collectors.toMap(PluginStatusDto::getLanguage, PluginStatusDto::getState, (first, second) -> first));
      for (var language : languages) {
        assertThat(stateByLanguage.get(language)).isIn(PluginStateDto.ACTIVE, PluginStateDto.SYNCED);
      }
    });
    waitUntilAnalysisReady();
  }

  protected static <T> T runFixtureIo(Callable<T> task) {
    return PlatformTestUtil.waitForFuture(ApplicationManager.getApplication().executeOnPooledThread(task));
  }

  protected void connectProjectTo(ServerConnection connection, String projectKey) {
    getGlobalSettings().addServerConnection(connection);
    getProjectSettings().bindTo(connection, projectKey);
  }

  protected void setProjectLevelExclusions(List<String> exclusions) {
    var projectSettings = getProjectSettings();
    projectSettings.setFileExclusions(exclusions);
    ProjectConfigurationListener projectListener = getProject().getMessageBus().syncPublisher(ProjectConfigurationListener.TOPIC);
    projectListener.changed(projectSettings);
  }

  protected void setGlobalLevelExclusions(List<String> exclusions) {
    getGlobalSettings().setFileExclusions(exclusions);
  }

  protected String getProjectBackendId() {
    return getProject().getProjectFilePath();
  }
}
