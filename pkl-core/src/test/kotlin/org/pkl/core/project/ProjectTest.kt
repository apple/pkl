/*
 * Copyright © 2024-2026 Apple Inc. and the Pkl project authors. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.pkl.core.project

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.regex.Pattern
import kotlin.io.path.createDirectories
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.pkl.commons.test.FileTestUtils
import org.pkl.commons.test.PackageServer
import org.pkl.commons.toPath
import org.pkl.commons.writeString
import org.pkl.core.*
import org.pkl.core.evaluatorSettings.PklEvaluatorSettings
import org.pkl.core.http.HttpClient
import org.pkl.core.packages.PackageUri

class ProjectTest {
  @Test
  fun loadFromPath(@TempDir path: Path) {
    val projectPath = path.resolve("PklProject")
    val expectedPackage =
      Package(
        "hawk",
        PackageUri("package://example.com/hawk@0.5.0"),
        Version.parse("0.5.0"),
        URI("https://example.com/hawk/0.5.0/hawk-0.5.0.zip"),
        "Some project about hawks",
        listOf("Birdy Bird <birdy@bird.com>"),
        URI("https://example.com/my/website"),
        URI("https://example.com/my/docs"),
        URI("https://example.com/my/repo"),
        "https://example.com/my/repo/0.5.0%{path}",
        "MIT",
        """
        # Some License text

        This is my license text
        """
          .trimIndent(),
        URI("https://example.com/my/issues"),
        listOf(Path.of("apiTest1.pkl"), Path.of("apiTest2.pkl")),
        listOf("PklProject", "PklProject.deps.json", ".**", "*.exe"),
      )
    val expectedSettings =
      PklEvaluatorSettings(
        mapOf("two" to "2"),
        mapOf("one" to "1"),
        listOf("foo:", "bar:").map(Pattern::compile),
        listOf("baz:", "biz:").map(Pattern::compile),
        null,
        false,
        path.resolve("cache/"),
        listOf(path.resolve("modulepath1/"), path.resolve("modulepath2/")),
        Duration.ofMinutes(5.0),
        path,
        null,
        null,
        null,
        null,
      )
    val expectedAnnotations =
      listOf(
        PObject(
          PClassInfo.Deprecated,
          mapOf("since" to "1.2", "message" to "do not use", "replaceWith" to "somethingElse"),
        ),
        PObject(PClassInfo.Unlisted, mapOf()),
        PObject(PClassInfo.ModuleInfo, mapOf("minPklVersion" to "0.26.0")),
      )
    projectPath.writeString(
      """
      @Deprecated { since = "1.2"; message = "do not use"; replaceWith = "somethingElse" }
      @Unlisted
      @ModuleInfo { minPklVersion = "0.26.0" }
      amends "pkl:Project"

      evaluatorSettings {
        timeout = 5.min
        rootDir = "."
        noCache = false
        moduleCacheDir = "cache/"
        env {
          ["one"] = "1"
        }
        externalProperties {
          ["two"] = "2"
        }
        modulePath {
          "modulepath1/"
          "modulepath2/"
        }
        allowedModules {
          "foo:"
          "bar:"
        }
        allowedResources {
          "baz:"
          "biz:"
        }
      }

      package {
        name = "hawk"
        baseUri = "package://example.com/hawk"
        version = "0.5.0"
        description = "Some project about hawks"
        packageZipUrl = "https://example.com/hawk/\(version)/hawk-\(version).zip"
        authors {
          "Birdy Bird <birdy@bird.com>"
        }
        license = "MIT"
        sourceCode = "https://example.com/my/repo"
        sourceCodeUrlScheme = "https://example.com/my/repo/\(version)%{path}"
        documentation = "https://example.com/my/docs"
        website = "https://example.com/my/website"
        licenseText = ""${'"'}
          # Some License text
          
          This is my license text
          ""${'"'}
        apiTests {
          "apiTest1.pkl"
          "apiTest2.pkl"
        }
        exclude { "*.exe" }
        issueTracker = "https://example.com/my/issues"
      }

      tests {
        "test1.pkl"
        "test2.pkl"
      }
      """
        .trimIndent()
    )
    val project = Project.loadFromPath(projectPath)
    assertThat(project.`package`).isEqualTo(expectedPackage)
    assertThat(project.resolvedEvaluatorSettings).isEqualTo(expectedSettings)
    assertThat(project.annotations).isEqualTo(expectedAnnotations)
    assertThat(project.tests)
      .isEqualTo(listOf(path.resolve("test1.pkl"), path.resolve("test2.pkl")))
  }

  @Test
  fun `load from a URI containing non-ASCII characters`(@TempDir path: Path) {
    val projectDir = path.resolve("项目 100%").createDirectories()
    val projectPath = projectDir.resolve("PklProject")
    projectPath.writeString(
      """
      amends "pkl:Project"

      evaluatorSettings {
        rootDir = "."
      }
      """
        .trimIndent()
    )

    // Windows can leave non-ASCII characters unescaped in a URI returned by Path.toUri().
    val projectUri = URI("file", "", projectPath.toUri().path, null)
    val project = Project.load(ModuleSource.uri(projectUri))

    assertThat(Files.isSameFile(project.resolvedEvaluatorSettings.rootDir(), projectDir)).isTrue()
  }

  @Test
  fun `loadFromPath() resolvedEvaluatorSettings`(@TempDir path: Path) {
    val projectPath =
      path.resolve("PklProject").also {
        it.writeString(
          """
          amends "pkl:Project"

          projectFileUri = "file:///path/to/PklProject"

          evaluatorSettings {
            rootDir = "."
            moduleCacheDir = "cache/"
            modulePath {
              "modulepath1/"
              "modulepath2/"
            }
          }
          """
            .trimIndent()
        )
      }
    val project = Project.loadFromPath(projectPath)
    assertThat(project.resolvedEvaluatorSettings)
      .usingRecursiveComparison()
      .isEqualTo(
        PklEvaluatorSettings(
          null,
          null,
          null,
          null,
          null,
          null,
          Path.of("/path/to/cache/"),
          listOf(Path.of("/path/to/modulepath1/"), Path.of("/path/to/modulepath2/")),
          null,
          Path.of("/path/to"),
          null,
          null,
          null,
          null,
        )
      )
  }

  @Test
  fun `load wrong type`(@TempDir path: Path) {
    val projectPath = path.resolve("PklProject")
    projectPath.writeString(
      """
      module com.apple.Foo

      foo = 1
      """
        .trimIndent()
    )
    assertThatCode { Project.loadFromPath(projectPath, SecurityManagers.defaultManager, null) }
      .hasMessageContaining("be of type `pkl.Project`, but got type `com.apple.Foo`")
  }

  @Test
  fun `evaluate project module -- invalid checksum`() {
    PackageServer().use { server ->
      val projectDir = Path.of(javaClass.getResource("badProjectChecksum2/")!!.toURI())
      val project = Project.loadFromPath(projectDir.resolve("PklProject"))
      val httpClient =
        HttpClient.builder()
          .addCertificates(FileTestUtils.selfSignedCertificatePem)
          .setTestPort(server.port)
          .build()
      val evaluator =
        EvaluatorBuilder.preconfigured()
          .applyFromProject(project)
          .setModuleCacheDir(null)
          .setHttpClient(httpClient)
          .build()
      assertThatCode { evaluator.evaluate(ModuleSource.path(projectDir.resolve("bug.pkl"))) }
        .hasMessageStartingWith(
          """
        –– Pkl Error ––
        Cannot download package `package://localhost:0/fruit@1.0.5` because the computed checksum for package metadata does not match the expected checksum.
        
        Computed checksum: "${PackageServer.FRUIT_SHA}"
        Expected checksum: "intentionally bogus checksum"
        Asset URL: "https://localhost:0/fruit@1.0.5"
        
        1 | import "@fruit/Fruit.pkl"
            ^^^^^^^^^^^^^^^^^^^^^^^^^
      """
            .trimIndent()
        )
    }
  }

  @Test
  fun `fails if project has cyclical dependencies`() {
    val projectPath = javaClass.getResource("projectCycle1/PklProject")!!.toURI().toPath()
    val e = assertThrows<PklException> { Project.loadFromPath(projectPath) }
    val cleanMsg = e.message!!.replace(Regex("file:///.*/resources/test"), "file://")
    assertThat(cleanMsg)
      .isEqualTo(
        """
        –– Pkl Error ––
        Local project dependencies cannot be circular.

        Cycle:
        ┌─>
        │  file:///org/pkl/core/project/projectCycle2/PklProject
        │
        │  file:///org/pkl/core/project/projectCycle3/PklProject
        └─
        """
          .trimIndent()
      )
  }

  @Test
  fun `fails if a project has cyclical dependencies -- multiple cycles found`() {
    val projectPath = javaClass.getResource("projectCycle4/PklProject")!!.toURI().toPath()
    val e = assertThrows<PklException> { Project.loadFromPath(projectPath) }
    val cleanMsg = e.message!!.replace(Regex("file://.*/resources/test"), "file://")
    assertThat(cleanMsg)
      .isEqualTo(
        """
        –– Pkl Error ––
        Local project dependencies cannot be circular.

        The following circular imports were found.
        Not all of them are necessarily problematic.
        The problematic cycles are those declared as local dependencies.

        Cycle 1:
        ┌─>
        │  file:///org/pkl/core/project/projectCycle2/PklProject
        │
        │  file:///org/pkl/core/project/projectCycle3/PklProject
        └─

        Cycle 2:
        ┌─>
        │  file:///org/pkl/core/project/projectCycle4/PklProject
        └─

        """
          .trimIndent()
      )
  }

  @Test
  fun `external readers -- executable path is relative to project dir`(@TempDir tempDir: Path) {
    val projectDir = tempDir.resolve("project").also { it.createDirectories() }
    val pklProject =
      projectDir.resolve("PklProject").also {
        it.writeString(
          // language=pkl
          """
          amends "pkl:Project"

          evaluatorSettings {
            externalModuleReaders {
              ["foo"] {
                executable = "foo/bar/baz"
              }
            }
          }
          """
            .trimIndent()
        )
      }
    val project = Project.loadFromPath(pklProject, SecurityManagers.defaultManager, null)
    assertThat(project.resolvedEvaluatorSettings.externalModuleReaders).hasSize(1)
    assertThat(project.resolvedEvaluatorSettings.externalModuleReaders?.get("foo")!!.executable())
      .isEqualTo(projectDir.resolve("foo/bar/baz").toString())
  }

  @Test
  fun `external readers -- executable is unmodified simple name`(@TempDir tempDir: Path) {
    val projectDir = tempDir.resolve("project").also { it.createDirectories() }
    val pklProject =
      projectDir.resolve("PklProject").also {
        it.writeString(
          // language=pkl
          """
          amends "pkl:Project"

          evaluatorSettings {
            externalModuleReaders {
              ["foo"] {
                executable = "my-command"
              }
            }
          }
          """
            .trimIndent()
        )
      }

    val project = Project.loadFromPath(pklProject, SecurityManagers.defaultManager, null)
    assertThat(project.evaluatorSettings.externalModuleReaders).hasSize(1)
    assertThat(project.evaluatorSettings.externalModuleReaders?.get("foo")!!.executable())
      .isEqualTo("my-command")
  }

  @Test
  fun `loadFromPath uses the given module cache dir`(@TempDir tempDir: Path) {
    val cacheDir = tempDir.resolve("cache").also(PackageServer::populateCacheDir)
    val pklProject = tempDir.resolve("PklProject").writeString(PROJECT_IMPORTING_PACKAGE)
    val project =
      Project.loadFromPath(
        pklProject,
        SecurityManagers.defaultManager,
        null,
        StackFrameTransformers.empty,
        mapOf(),
        false,
        cacheDir,
      )
    assertThat(project.evaluatorSettings.externalProperties).containsEntry("fruit", "Apple")
  }

  @Test
  fun `loadFromPath does not use a cache if module cache dir is null`(@TempDir tempDir: Path) {
    val pklProject = tempDir.resolve("PklProject").writeString(PROJECT_IMPORTING_PACKAGE)
    assertThrows<PklException> {
      Project.loadFromPath(
        pklProject,
        SecurityManagers.defaultManager,
        null,
        StackFrameTransformers.empty,
        mapOf(),
        false,
        null,
      )
    }
  }

  companion object {
    // `localhost:0` is never reachable without a test HTTP client, so this package can only be
    // resolved from a pre-populated cache dir.
    private val PROJECT_IMPORTING_PACKAGE =
      // language=pkl
      """
      amends "pkl:Project"

      import "package://localhost:0/fruit@1.0.5#/catalog/apple.pkl"

      evaluatorSettings {
        externalProperties {
          ["fruit"] = apple.name
        }
      }
      """
        .trimIndent()
  }
}
