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
package org.sonarlint.intellij.gradle;

import java.util.ArrayList;
import java.util.List;
import org.gradle.api.tasks.testing.Test;

/**
 * The backend reads extra JVM options from the SONARLINT_JVM_OPTS environment variable and splits them on spaces.
 */
public final class SonarlintJvmOpts {

  private static final String VARIABLE = "SONARLINT_JVM_OPTS";

  private SonarlintJvmOpts() {
  }

  /**
   * Adds {@code options} after those the task already sets, or else after those of the build environment.
   */
  public static void append(Test task, String... options) {
    var current = task.getEnvironment().get(VARIABLE);
    var existing = current != null ? current.toString() : System.getenv(VARIABLE);
    var all = new ArrayList<String>();
    if (existing != null && !existing.isBlank()) {
      all.add(existing);
    }
    all.addAll(List.of(options));
    task.environment(VARIABLE, String.join(" ", all));
  }
}
