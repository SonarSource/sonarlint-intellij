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

import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

/**
 * Stands in for binaries.sonarsource.com while the tests run, so SLOOP downloads the analyzers that are not bundled from
 * the directory `prepareFakeBinaries` fills instead of from the internet. SLOOP verifies each download against the
 * signature it ships, so that directory holds the real analyzer JARs. A missing file answers 404 and the download fails.
 * It starts when the first task using it runs and stops at the end of the build, even when tests fail.
 */
public abstract class FakeBinariesServer implements BuildService<FakeBinariesServer.Params>, AutoCloseable {

  public interface Params extends BuildServiceParameters {
    DirectoryProperty getRoot();
  }

  private final HttpServer server;

  public FakeBinariesServer() {
    var root = getParameters().getRoot().get().getAsFile().toPath().toAbsolutePath().normalize();
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    server.createContext("/", exchange -> {
      try {
        var file = root.resolve(exchange.getRequestURI().getPath().replaceFirst("^/", "")).normalize();
        if (!"GET".equals(exchange.getRequestMethod()) || !file.startsWith(root) || !Files.isRegularFile(file)) {
          exchange.sendResponseHeaders(404, -1);
        } else {
          exchange.sendResponseHeaders(200, Files.size(file));
          try (var body = exchange.getResponseBody()) {
            Files.copy(file, body);
          }
        }
      } finally {
        exchange.close();
      }
    });
    server.start();
  }

  /**
   * Path of an analyzer JAR on binaries.sonarsource.com, for example {@code Distribution/sonar-text-plugin/sonar-text-plugin-2.1.jar},
   * so the URLs SLOOP builds from its catalog resolve.
   */
  public static String distributionPath(String jarName) {
    var artifactId = jarName.substring(0, jarName.lastIndexOf('-'));
    return "Distribution/" + artifactId + "/" + jarName;
  }

  /**
   * SLOOP only accepts the analyzer versions listed in the catalog of SonarLint Core, so the JARs served must be those.
   *
   * @param expectedVersions served version by catalog key prefix, for example {@code text} for {@code text.plugin.version}
   */
  public static void checkCoreCatalog(File sonarlintCoreJar, Map<String, String> expectedVersions) {
    var catalog = new Properties();
    try (var jar = new ZipFile(sonarlintCoreJar)) {
      var entry = jar.getEntry("ondemand/plugins.properties");
      if (entry == null) {
        throw new GradleException("No analyzer catalog (ondemand/plugins.properties) in " + sonarlintCoreJar);
      }
      try (var in = jar.getInputStream(entry)) {
        catalog.load(in);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    var mismatches = new TreeMap<String, String>();
    expectedVersions.forEach((key, served) -> {
      var expected = catalog.getProperty(key + ".plugin.version");
      if (!served.equals(expected)) {
        mismatches.put(key, "served " + served + ", SonarLint Core expects " + expected);
      }
    });
    if (!mismatches.isEmpty()) {
      throw new GradleException("Update the fake binaries versions in gradle/libs.versions.toml to match SonarLint Core: " + mismatches);
    }
  }

  public String getUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
