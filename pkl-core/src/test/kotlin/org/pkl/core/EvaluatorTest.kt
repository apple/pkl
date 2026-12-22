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
package org.pkl.core

import java.io.File
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import java.util.regex.Pattern
import kotlin.io.encoding.Base64
import kotlin.io.path.createParentDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.writeText
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import org.msgpack.core.MessagePack
import org.pkl.commons.createTempFile
import org.pkl.commons.test.PackageServer
import org.pkl.commons.toPath
import org.pkl.commons.writeString
import org.pkl.core.ModuleSource.*
import org.pkl.core.module.ModuleKey
import org.pkl.core.module.ModuleKeyFactories
import org.pkl.core.module.ModuleKeyFactory
import org.pkl.core.module.ResolvedModuleKey
import org.pkl.core.project.Project
import org.pkl.core.resource.Resource
import org.pkl.core.resource.ResourceReader
import org.pkl.core.util.IoUtils

class EvaluatorTest {
  companion object {
    private val evaluator = Evaluator.preconfigured()

    @Suppress("ConstPropertyName") private const val sourceText = "name = \"pigeon\"; age = 10 + 20"

    private object CustomModuleKeyFactory : ModuleKeyFactory {
      override fun create(uri: URI): Optional<ModuleKey> {
        return if (uri.scheme == "custom") Optional.of(CustomModuleKey(uri))
        else Optional.empty<ModuleKey>()
      }
    }

    private class CustomModuleKey(private val uri: URI) : ModuleKey, ResolvedModuleKey {
      override fun hasHierarchicalUris(): Boolean = true

      override fun isGlobbable(): Boolean = false

      override fun getOriginal(): ModuleKey = this

      override fun getUri(): URI = uri

      override fun loadSource(): String =
        javaClass.classLoader.getResourceAsStream(uri.path.drop(1))!!.use {
          it.readAllBytes().toString(StandardCharsets.UTF_8)
        }

      override fun resolve(securityManager: SecurityManager): ResolvedModuleKey = this
    }

    @AfterAll
    @JvmStatic
    fun afterAll() {
      evaluator.close()
    }
  }

  @Test
  fun `evaluate text`() {
    val module = evaluator.evaluate(text(sourceText))
    checkModule(module)
  }

  @Test
  fun `evaluate text with dynamic entry keyed by a non-identifier value`() {
    val module = evaluator.evaluate(text("""result = new Dynamic { [5.s] = "value" }"""))
    val result = module.getProperty("result") as PObject
    assertThat(result.properties).containsEntry("5.s", "value")
  }

  @Test
  fun `evaluate text with relative import`() {
    val e = assertThrows<PklException> { evaluator.evaluate(text("import \"foo.bar\"")) }
    assertThat(e).hasMessageContaining("Module `repl:text` cannot have a relative import URI.")
  }

  @Test
  fun `evaluate named module`() {
    val module = evaluator.evaluate(modulePath("org/pkl/core/EvaluatorTest.pkl"))
    checkModule(module)
  }

  @Test
  fun `evaluate non-existing named module`() {
    val e = assertThrows<PklException> { evaluator.evaluate(modulePath("non/existing.pkl")) }
    assertThat(e).hasMessageContaining("Cannot find module `modulepath:/non/existing.pkl`.")
  }

  @Test
  fun `evaluate file`(@TempDir tempDir: Path) {
    val file = tempDir.createTempFile()
    Files.writeString(file, sourceText)

    val module = evaluator.evaluate(path(file))
    checkModule(module)
  }

  @Test
  fun `evaluate non-existing file`() {
    val file = File("/non/existing")
    val e = assertThrows<PklException> { evaluator.evaluate(file(file)) }
    assertThat(e).hasMessageContaining("Cannot find module `${file.toPath().toUri()}`.")
  }

  @Test
  fun `evaluate path`(@TempDir tempDir: Path) {
    val path = tempDir.createTempFile()
    Files.writeString(path, sourceText)

    val module = evaluator.evaluate(path(path))
    checkModule(module)
  }

  @Test
  fun `evaluate non-existing path`() {
    val path = "/non/existing".toPath()
    val e = assertThrows<PklException> { evaluator.evaluate(path(path)) }
    assertThat(e).hasMessageContaining("Cannot find module `${path.toUri()}`.")
  }

  @Test
  fun `evaluate zip file system path`(@TempDir tempDir: Path) {
    val zipFile = createModulesZip(tempDir)
    // cast required to compile on JDK 14+ (which adds new overload)
    FileSystems.newFileSystem(zipFile, null as ClassLoader?).use { zipFs ->
      val file = zipFs.getPath("foo/bar/module1.pkl")
      val module = evaluator.evaluate(path(file))
      checkModule(module)
    }
  }

  @Test
  fun `evaluate non-existing zip file system path`(@TempDir tempDir: Path) {
    val zipFile = createModulesZip(tempDir)
    // cast required to compile on JDK 14+ (which adds new overload)
    FileSystems.newFileSystem(zipFile, null as ClassLoader?).use { zipFs ->
      val file = zipFs.getPath("non/existing")
      val e = assertThrows<PklException> { evaluator.evaluate(path(file)) }
      assertThat(e)
        .hasMessageContaining("Cannot find module `jar:file:")
        .hasMessageContaining("non/existing")
    }
  }

  @Test
  fun `evaluate URI`(@TempDir tempDir: Path) {
    val path = tempDir.createTempFile()
    Files.writeString(path, sourceText)

    val module = evaluator.evaluate(uri(path.toUri()))
    checkModule(module)
  }

  @Test
  fun `evaluate non-existing URI`() {
    val e =
      assertThrows<PklException> { evaluator.evaluate(uri(URI("https://localhost/non/existing"))) }
    assertThat(e).hasMessageContaining("I/O error loading module `https://localhost/non/existing`.")
  }

  @Test
  fun `evaluate jar URI`(@TempDir tempDir: Path) {
    val zipFile = createModulesZip(tempDir)
    val module = evaluator.evaluate(uri(URI("jar:${zipFile.toUri()}!/foo/bar/module1.pkl")))
    checkModule(module)
  }

  @Test
  fun `evaluate jar URI with non-existing archive`() {
    val moduleUri = URI("jar:file:///non/existing!/bar.pkl")
    val e = assertThrows<PklException> { evaluator.evaluate(uri(moduleUri)) }
    assertThat(e).hasMessageContaining("Cannot find module `$moduleUri`.")
  }

  @Test
  fun `evaluate jar URI with non-existing archive path`(@TempDir tempDir: Path) {
    val zipFile = createModulesZip(tempDir)
    val moduleUri = URI("jar:${zipFile.toUri()}!/non/existing")
    val e = assertThrows<PklException> { evaluator.evaluate(uri(moduleUri)) }
    assertThat(e).hasMessageContaining("Cannot find module `$moduleUri`.")
  }

  @Test
  fun `evaluate module with relative URI`() {
    val e = assertThrows<PklException> { evaluator.evaluate(create(URI("foo.bar"), "")) }

    assertThat(e).hasMessageContaining("Cannot evaluate relative module URI `foo.bar`.")
  }

  @Test
  fun `evaluating a broken module multiple times results in the same error every time`() {
    val e1 =
      assertThrows<PklException> {
        evaluator.evaluate(modulePath("org/pkl/core/brokenModule1.pkl"))
      }
    val e2 =
      assertThrows<PklException> {
        evaluator.evaluate(modulePath("org/pkl/core/brokenModule1.pkl"))
      }
    assertThat(e2.message).isEqualTo(e1.message)

    val e3 =
      assertThrows<PklException> {
        evaluator.evaluate(modulePath("org/pkl/core/brokenModule2.pkl"))
      }
    val e4 =
      assertThrows<PklException> {
        evaluator.evaluate(modulePath("org/pkl/core/brokenModule2.pkl"))
      }
    assertThat(e4.message).isEqualTo(e3.message)
  }

  @Test
  fun `evaluation timeout`() {
    val evaluator =
      EvaluatorBuilder.preconfigured().setTimeout(java.time.Duration.ofMillis(100)).build()
    val e =
      assertThrows<PklException> {
        evaluator.evaluate(
          text(
            """
            function fib(n) = if (n < 2) 0 else fib(n - 1) + fib(n - 2)
            x = fib(100)
            """
              .trimIndent()
          )
        )
      }
    assertThat(e.message).contains("timed out")
  }

  @Test
  fun `stack overflow`() {
    val evaluator = Evaluator.preconfigured()
    val e =
      assertThrows<PklException> {
        evaluator.evaluate(
          text(
            """
            a = b
            b = c
            c = a
            """
              .trimIndent()
          )
        )
      }
    assertThat(e.message).contains("A stack overflow occurred.")
  }

  @Test
  fun `cannot import module located outside root dir`(@TempDir tempDir: Path) {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        rootDir = tempDir
        build()
      }

    val module = tempDir.resolve("test.pkl").writeString("amends \"/non/existing.pkl\"")

    val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
    assertThat(e.message)
      .contains(
        "Refusing to load module `file:///non/existing.pkl` because it is not within the root directory (`--root-dir`)."
      )
  }

  @Test
  fun `cannot import module from zip filesystem located outside root dir`(
    @TempDir tempDir: Path,
    @TempDir forbidden: Path,
  ) {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        rootDir = tempDir
        build()
      }

    val zipFile = createModulesZip(forbidden)

    val module =
      tempDir
        .resolve("test.pkl")
        .writeString("res = import(\"jar:${zipFile.toUri()}!/foo/var/module1.pkl\")")

    val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
    assertThat(e)
      .hasMessageContaining(
        "Refusing to load module `jar:${zipFile.toUri()}!/foo/var/module1.pkl` because it is not within the root directory (`--root-dir`)."
      )
  }

  @Test
  fun `cannot read resource from zip filesystem located outside root dir`(
    @TempDir tempDir: Path,
    @TempDir forbidden: Path,
  ) {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        rootDir = tempDir
        allowedResources.add(Pattern.compile("jar:file:"))
        build()
      }

    val zipFile = createModulesZip(forbidden)

    val module =
      tempDir
        .resolve("test.pkl")
        .writeString("res = read(\"jar:${zipFile.toUri()}!/foo/var/module1.pkl\")")

    val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
    assertThat(e)
      .hasMessageContaining(
        "Refusing to read resource `jar:${zipFile.toUri()}!/foo/var/module1.pkl` because it is not within the root directory (`--root-dir`)."
      )
  }

  // Can't reliably create symlinks on Windows.
  // Might get errors like "A required privilege is not held by the client".
  @Test
  @DisabledOnOs(OS.WINDOWS)
  fun `cannot read resource from zip filesystem with real path outside root dir`(
    @TempDir tempDir: Path,
    @TempDir forbidden: Path,
  ) {
    val tempDirRealPath = tempDir.toRealPath()
    val forbiddenRealPath = forbidden.toRealPath()
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        rootDir = tempDirRealPath
        allowedModules.add(Pattern.compile("jar:file:"))
        build()
      }

    val zipFile = createModulesZip(forbiddenRealPath)

    val zipSymlink = tempDirRealPath.resolve("symlinked.zip").createSymbolicLinkPointingTo(zipFile)

    val module =
      tempDirRealPath
        .resolve("test.pkl")
        .writeString("res = import(\"jar:${zipSymlink.toUri()}!/foo/bar/module1.pkl\")")

    val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
    assertThat(e)
      .hasMessageContaining(
        "Refusing to load module `jar:${zipSymlink.toUri()}!/foo/bar/module1.pkl` because it is not within the root directory (`--root-dir`)."
      )
  }

  @Test
  fun `cannot read resource located outside root dir`(@TempDir tempDir: Path) {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        rootDir = tempDir
        build()
      }

    val module = tempDir.resolve("test.pkl").writeString("res = read(\"/bar.txt\")")

    val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
    assertThat(e)
      .hasMessageContaining(
        "Refusing to read resource `file:///bar.txt` because it is not within the root directory (`--root-dir`)."
      )
  }

  private fun evaluatorAllowingOnly(allowedDir: Path): Evaluator {
    val allowedUri = allowedDir.toUri().toString()
    val allowed = Pattern.compile(Pattern.quote(allowedUri))
    val allowedJar = Pattern.compile(Pattern.quote("jar:$allowedUri"))
    return with(EvaluatorBuilder.preconfigured()) {
      setAllowedModules(
        listOf(Pattern.compile("pkl:"), Pattern.compile("repl:"), allowed, allowedJar)
      )
      setAllowedResources(listOf(allowed, allowedJar))
      build()
    }
  }

  /** Creates `allowed/` and `secret/` directories inside [tempDir], and returns `allowed/`. */
  private fun setUpAllowedAndSecretDirs(tempDir: Path): Path {
    // resolve symlinks (e.g. `/var` -> `/private/var` on macOS) so that module URIs match
    val allowedDir = tempDir.toRealPath().resolve("allowed")
    allowedDir.resolve("ok.pkl").createParentDirectories().writeText("x = 1")
    allowedDir.resolve("ok.txt").writeText("ok")
    val secretDir = allowedDir.resolveSibling("secret")
    secretDir.resolve("secret.pkl").createParentDirectories().writeText("x = 2")
    secretDir.resolve("secret.txt").writeText("secret")
    return allowedDir
  }

  @Test
  fun `allowed modules - baseline - can import module inside allowed dir`(@TempDir tempDir: Path) {
    val allowedDir = setUpAllowedAndSecretDirs(tempDir)
    val allowedUri = allowedDir.toUri()
    val module = allowedDir.resolve("test.pkl").writeString("res = import(\"${allowedUri}ok.pkl\")")
    val result = evaluatorAllowingOnly(allowedDir).evaluateExpression(path(module), "res.x")
    assertThat(result).isEqualTo(1L)
  }

  @Test
  fun `allowed modules - cannot import module using path traversal`(@TempDir tempDir: Path) {
    val allowedDir = setUpAllowedAndSecretDirs(tempDir)
    val allowedUri = allowedDir.toUri()
    val evaluator = evaluatorAllowingOnly(allowedDir)
    for (traversal in listOf("../", "%2e%2e/", "%2e./", ".%2e/", "..%2f", "%2e%2e%2f", ".%2E%2F")) {
      val module =
        allowedDir
          .resolve("test.pkl")
          .writeString("res = import(\"${allowedUri}${traversal}secret/secret.pkl\")")
      val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
      assertThat(e)
        .hasMessageContaining("/secret/")
        .hasMessageContaining("module allowlist (`--allowed-modules`)")
    }
  }

  @Test
  fun `allowed modules - cannot import module glob using path traversal`(@TempDir tempDir: Path) {
    val allowedDir = setUpAllowedAndSecretDirs(tempDir)
    val allowedUri = allowedDir.toUri()
    val evaluator = evaluatorAllowingOnly(allowedDir)
    for (traversal in listOf("../", "%2e%2e/", "..%2f", "%2e%2e%2f")) {
      val module =
        allowedDir
          .resolve("test.pkl")
          .writeString("res = import*(\"${allowedUri}${traversal}secret/*.pkl\")")
      val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
      assertThat(e)
        .hasMessageContaining("/secret/")
        .hasMessageContaining("module allowlist (`--allowed-modules`)")
    }
  }

  @Test
  fun `allowed modules - cannot import module from jar using path traversal`(
    @TempDir tempDir: Path
  ) {
    val allowedDir = setUpAllowedAndSecretDirs(tempDir)
    val allowedUri = allowedDir.toUri()
    createModulesZip(allowedDir.resolveSibling("secret"))
    val evaluator = evaluatorAllowingOnly(allowedDir)
    for (traversal in listOf("../", "%2e%2e/", "..%2f", "%2e%2e%2f")) {
      val module =
        allowedDir
          .resolve("test.pkl")
          .writeString(
            "res = import(\"jar:${allowedUri}${traversal}secret/modules.zip!/foo/baz/module2.pkl\")"
          )
      val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
      assertThat(e)
        .hasMessageContaining("/secret/modules.zip")
        .hasMessageContaining("module allowlist (`--allowed-modules`)")
    }
  }

  @Test
  fun `allowed resources - baseline - can read resource inside allowed dir`(
    @TempDir tempDir: Path
  ) {
    val allowedDir = setUpAllowedAndSecretDirs(tempDir)
    val allowedUri = allowedDir.toUri()
    val module =
      allowedDir.resolve("test.pkl").writeString("res = read(\"${allowedUri}ok.txt\").text")
    val result = evaluatorAllowingOnly(allowedDir).evaluateExpression(path(module), "res")
    assertThat(result).isEqualTo("ok")
  }

  @Test
  fun `allowed resources - cannot read resource using path traversal`(@TempDir tempDir: Path) {
    val allowedDir = setUpAllowedAndSecretDirs(tempDir)
    val allowedUri = allowedDir.toUri()
    val evaluator = evaluatorAllowingOnly(allowedDir)
    for (traversal in listOf("../", "%2e%2e/", "%2e./", ".%2e/", "..%2f", "%2e%2e%2f", ".%2E%2F")) {
      val module =
        allowedDir
          .resolve("test.pkl")
          .writeString("res = read(\"${allowedUri}${traversal}secret/secret.txt\").text")
      val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
      assertThat(e)
        .hasMessageContaining("/secret/")
        .hasMessageContaining("resource allowlist (`--allowed-resources`)")
    }
  }

  @Test
  fun `allowed resources - cannot read resource glob using path traversal`(@TempDir tempDir: Path) {
    val allowedDir = setUpAllowedAndSecretDirs(tempDir)
    val allowedUri = allowedDir.toUri()
    val evaluator = evaluatorAllowingOnly(allowedDir)
    for (traversal in listOf("../", "%2e%2e/", "..%2f", "%2e%2e%2f")) {
      val module =
        allowedDir
          .resolve("test.pkl")
          .writeString("res = read*(\"${allowedUri}${traversal}secret/*.txt\")")
      val e = assertThrows<PklException> { evaluator.evaluate(path(module)) }
      assertThat(e)
        .hasMessageContaining("/secret/")
        .hasMessageContaining("resource allowlist (`--allowed-resources`)")
    }
  }

  @Test
  fun `multiple-file output`() {
    val evaluator = Evaluator.preconfigured()
    val program =
      """
      output {
        files {
          ["foo.yml"] {
            text = "foo: foo text"
          }
          ["bar.yml"] {
            text = "bar: bar text"
          }
          ["bar/biz.yml"] {
            text = "biz: bar biz"
          }
          ["bar/../bark.yml"] {
            text = "bark: bark bark"
          }
        }
      }
      """
        .trimIndent()
    val output = evaluator.evaluateOutputFiles(text(program))
    assertThat(output.keys).isEqualTo(setOf("foo.yml", "bar.yml", "bar/biz.yml", "bar/../bark.yml"))
    assertThat(output["foo.yml"]?.text).isEqualTo("foo: foo text")
    assertThat(output["bar.yml"]?.text).isEqualTo("bar: bar text")
    assertThat(output["bar/biz.yml"]?.text).isEqualTo("biz: bar biz")
    assertThat(output["bar/../bark.yml"]?.text).isEqualTo("bark: bark bark")
  }

  @Test
  fun `project set from modulepath`(@TempDir cacheDir: Path) {
    PackageServer.populateCacheDir(cacheDir)
    val evaluatorBuilder = EvaluatorBuilder.preconfigured().setModuleCacheDir(cacheDir)
    val project = Project.load(modulePath("/org/pkl/core/project/project5/PklProject"))
    val result =
      evaluatorBuilder.setProjectDependencies(project.dependencies).build().use { evaluator ->
        evaluator.evaluateOutputText(modulePath("/org/pkl/core/project/project5/main.pkl"))
      }
    assertThat(result)
      .isEqualTo(
        """
        prop1 {
          name = "Apple"
        }
        prop2 {
          res = 1
        }

        """
          .trimIndent()
      )
  }

  @Test
  fun `project set from custom ModuleKeyFactory`(@TempDir cacheDir: Path) {
    PackageServer.populateCacheDir(cacheDir)
    val evaluatorBuilder =
      with(EvaluatorBuilder.preconfigured()) {
        setAllowedModules(SecurityManagers.defaultAllowedModules + Pattern.compile("custom:"))
        setAllowedResources(SecurityManagers.defaultAllowedResources + Pattern.compile("custom:"))
        setModuleCacheDir(cacheDir)
        setModuleKeyFactories(
          listOf(
            CustomModuleKeyFactory,
            ModuleKeyFactories.standardLibrary,
            ModuleKeyFactories.pkg,
            ModuleKeyFactories.projectpackage,
            ModuleKeyFactories.file,
          )
        )
      }
    val project =
      evaluatorBuilder.build().use {
        Project.load(it, uri("custom:/org/pkl/core/project/project5/PklProject"))
      }

    val evaluator = evaluatorBuilder.setProjectDependencies(project.dependencies).build()
    val output = evaluator.use {
      it.evaluateOutputText(uri("custom:/org/pkl/core/project/project5/main.pkl"))
    }
    assertThat(output)
      .isEqualTo(
        """
        prop1 {
          name = "Apple"
        }
        prop2 {
          res = 1
        }

        """
          .trimIndent()
      )
  }

  @Test
  fun `project base path set to non-hierarchical scheme`() {
    class FooBarModuleKey(val moduleUri: URI) : ModuleKey, ResolvedModuleKey {
      override fun hasHierarchicalUris(): Boolean = false

      override fun isGlobbable(): Boolean = false

      override fun getOriginal(): ModuleKey = this

      override fun getUri(): URI = moduleUri

      override fun loadSource(): String =
        if (uri.schemeSpecificPart.endsWith("PklProject")) {
          """
          amends "pkl:Project"
          """
            .trimIndent()
        } else
          """
          birds = import("@birds/catalog/Ostrich.pkl")
          """
            .trimIndent()

      override fun resolve(securityManager: SecurityManager): ResolvedModuleKey {
        return this
      }
    }

    val fooBayModuleKeyFactory = ModuleKeyFactory { uri ->
      if (uri.scheme == "foobar") Optional.of(FooBarModuleKey(uri)) else Optional.empty()
    }

    val evaluatorBuilder =
      with(EvaluatorBuilder.preconfigured()) {
        setAllowedModules(SecurityManagers.defaultAllowedModules + Pattern.compile("foobar:"))
        setAllowedResources(SecurityManagers.defaultAllowedResources + Pattern.compile("foobar:"))
        setModuleKeyFactories(
          listOf(
            fooBayModuleKeyFactory,
            ModuleKeyFactories.standardLibrary,
            ModuleKeyFactories.pkg,
            ModuleKeyFactories.projectpackage,
            ModuleKeyFactories.file,
          )
        )
      }

    val project = evaluatorBuilder.build().use { Project.load(it, uri("foobar:foo/PklProject")) }
    val evaluator = evaluatorBuilder.setProjectDependencies(project.dependencies).build()
    assertThatCode { evaluator.use { it.evaluateOutputText(uri("foobar:baz")) } }
      .hasMessageContaining(
        "Cannot resolve dependency because project URI `foobar:foo/PklProject` does not have a hierarchical path."
      )
  }

  @Test
  fun `cannot glob import in local dependency from modulepath`(@TempDir cacheDir: Path) {
    PackageServer.populateCacheDir(cacheDir)
    val evaluatorBuilder = EvaluatorBuilder.preconfigured().setModuleCacheDir(cacheDir)
    val project = Project.load(modulePath("/org/pkl/core/project/project6/PklProject"))
    evaluatorBuilder.setProjectDependencies(project.dependencies).build().use { evaluator ->
      assertThatCode {
          evaluator.evaluateOutputText(
            modulePath("/org/pkl/core/project/project6/globWithinDependency.pkl")
          )
        }
        .hasMessageContaining(
          """
          Cannot resolve import in local dependency because scheme `modulepath` is not globbable.

          1 | res = import*("*.pkl")
                    ^^^^^^^^^^^^^^^^
          """
            .trimIndent()
        )
      assertThatCode {
          evaluator.evaluateOutputText(
            modulePath("/org/pkl/core/project/project6/globIntoDependency.pkl")
          )
        }
        .hasMessageContaining(
          """
          –– Pkl Error ––
          Cannot resolve import in local dependency because scheme `modulepath` is not globbable.

          1 | import* "@project7/*.pkl" as proj7Files
              ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
          """
            .trimIndent()
        )
    }
  }

  @Test
  fun `constraint failures activate instrumentation`() {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        powerAssertionsEnabled = true
        build()
      }

    assertThrows<PklException> {
      evaluator.evaluate(
        text(
          """
          foo: String(chars.first == "a") = "boo"
          """
            .trimIndent()
        )
      )
    }

    assertThat((evaluator as EvaluatorImpl).isInstrumentationEverUsed()).isTrue
  }

  @Test
  fun `union single-member constraint failures do not activate instrumentation`() {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        powerAssertionsEnabled = true
        build()
      }

    evaluator.evaluate(
      text(
        """
        foo: String(startsWith("a")) | String(startsWith("b")) | String(startsWith("c")) = "cool"
        """
          .trimIndent()
      )
    )

    assertThat((evaluator as EvaluatorImpl).isInstrumentationEverUsed()).isFalse
  }

  @Test
  fun `type test failures do not activate instrumentation`() {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        powerAssertionsEnabled = true
        build()
      }

    evaluator.evaluate(
      text(
        """
        foo = "bar" is Int(this > 0)
        """
          .trimIndent()
      )
    )

    assertThat((evaluator as EvaluatorImpl).isInstrumentationEverUsed()).isFalse
  }

  @Test
  fun `nested pkl-binary rendering produces correct results`() {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        allowedResources.add(Pattern.compile("b64:"))
        addResourceReader(
          object : ResourceReader {
            override fun getUriScheme() = "b64"

            override fun hasHierarchicalUris() = false

            override fun isGlobbable() = false

            override fun read(uri: URI): Optional<in Any> {
              val req = PklBinaryDecoder.decode(Base64.decode(uri.schemeSpecificPart)) as PObject
              val kind = req.getProperty("kind") as String
              return Optional.of(
                Resource(
                  uri,
                  when (kind) {
                    "enc" ->
                      Base64.encode((req.getProperty("input") as String).encodeToByteArray())
                        .encodeToByteArray()
                    "dec" -> Base64.decode(req.getProperty("input") as String)
                    else -> throw RuntimeException("unknown request kind $kind")
                  },
                )
              )
            }
          }
        )
        build()
      }

    evaluator.use {
      it.evaluate(
        text(
          """
          import "pkl:pklbinary"
          abstract class Base {
            fixed kind: String
            input: String
            local encodedRequest = new pklbinary.Renderer {}.renderValue(this).base64
            hidden fixed requestUri: String = "b64:\(encodedRequest)"
            hidden fixed result: Resource = read(requestUri) as Resource
          }
          class Enc extends Base {
            fixed kind: "enc"
          }
          class Dec extends Base {
            fixed kind: "dec"
          }
          local enc = new Enc { input = "hello world" }
          local dec = new Dec { input = enc.result.text }
          valid = if (enc.input == dec.result.text) true else throw("pklbinary.Renderer reuse bug")
          """
            .trimIndent()
        )
      )
    }
  }

  @Test
  fun `pkl-binary counts members evaluated during dynamic equality`() {
    val data =
      evaluator.evaluateExpressionPklBinary(
        text(
          """
          x = new Dynamic { c = 1; a = x == new Dynamic {} }
          y = "after"
          z = new Listing { 1; 2 }
          """
            .trimIndent()
        ),
        "module",
      )

    val module = PklBinaryDecoder.decode(data) as PModule
    assertThat(module.properties).containsOnlyKeys("x", "y", "z")
    val dynamic = module.getProperty("x") as PObject
    assertThat(dynamic.properties).containsOnlyKeys("c", "a")
    assertThat(dynamic.properties).containsEntry("c", 1L).containsEntry("a", false)
    assertThat(module.getProperty("y")).isEqualTo("after")
    assertThat(module.getProperty("z")).isEqualTo(listOf(1L, 2L))

    MessagePack.newDefaultUnpacker(data).use { unpacker ->
      unpacker.skipValue()
      assertThat(unpacker.hasNext()).isFalse
    }
  }

  @Test
  fun `power assertions work with test facts with unavailable source section`() {
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        powerAssertionsEnabled = true
        build()
      }

    assertDoesNotThrow {
      evaluator.evaluateTest(
        text(
          """
          amends "pkl:test"
          facts {
            ["foo"] {
              ...List(false)
            }
          }
          """
            .trimIndent()
        ),
        false,
      )
    }
  }

  @Test
  fun `eval dependency notation as a module source`(@TempDir tempDir: Path) {
    PackageServer.populateCacheDir(tempDir)
    val project = Project.load(modulePath("org/pkl/core/project/project5/PklProject"))
    val evaluator =
      with(EvaluatorBuilder.preconfigured()) {
        moduleCacheDir = tempDir
        applyFromProject(project)
        build()
      }
    val outputText = evaluator.evaluateOutputText(uri("@fruit/catalog/apple.pkl"))
    assertThat(outputText)
      .isEqualTo(
        """
        name = "Apple"

        """
          .trimIndent()
      )
  }

  @Test
  fun `eval dependency notation -- no project configured`() {
    val evaluator = Evaluator.preconfigured()
    assertThatCode { evaluator.evaluateOutputText(uri("@fruit/catalog/apple.pkl")) }
      .hasMessageContaining("Cannot resolve dependency because there is no project found.")
  }

  @Test
  fun `eval schema when property has a ConvertProperty annotation`() {
    // this fails when `ConvertProperty.render` is not hidden
    // because module schema generation exports all annotations
    // and this annotation has a Function2 property that is not exportable
    val evaluator = Evaluator.preconfigured()
    assertThatCode {
        evaluator.evaluateSchema(
          text(
            """
            @ConvertProperty {
              render = (prop, ) -> prop
            }
            foo: String
            """
              .trimIndent()
          )
        )
      }
      .doesNotThrowAnyException()
  }

  @Test
  fun `eval schema containing a parameterized Class type`() {
    val evaluator = Evaluator.preconfigured()
    val schema =
      evaluator.evaluateSchema(
        text(
          """
          foo: Class<Int>
          """
            .trimIndent()
        )
      )
    val fooType = schema.moduleClass.properties["foo"]?.type as? PType.Class
    assertThat(fooType?.pClass?.info).isEqualTo(PClassInfo.Class)
    val argType = fooType?.typeArguments?.single() as? PType.Class
    assertThat(argType?.pClass?.info).isEqualTo(PClassInfo.Int)
  }

  @Test
  fun `concurrent evals`() {
    val exceptions = mutableListOf<Throwable>()
    val threads =
      (0..10).map {
        Thread { Evaluator.preconfigured().use { ev -> ev.evaluateOutputText(text("foo = 1")) } }
          .also { t ->
            t.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, e ->
              synchronized(exceptions) { exceptions.add(e) }
            }
            t.start()
          }
      }
    for (t in threads) t.join()
    exceptions.firstOrNull()?.let { throw it }
  }

  @Test
  fun `method call type args are obeyed for stdlib methods when test mode is off`() {
    val evaluator = Evaluator.preconfigured()
    assertThatCode {
        evaluator.evaluateOutputText(
          text(
            """
            res = List(1, 2, 3).map<String>((it) -> it + 1)
            """
              .trimIndent()
          )
        )
      }
      .hasMessageContaining("Expected value of type `String`, but got type `Int`.")
  }

  private fun checkModule(module: PModule) {
    assertThat(module.properties.size).isEqualTo(2)
    assertThat(module.getProperty("name")).isEqualTo("pigeon")
    assertThat(module.getProperty("age")).isEqualTo(30L)
  }

  private fun createModulesZip(tempDir: Path): Path {
    val modulesDir = tempDir.resolve("modules")
    val module1 = modulesDir.resolve("foo/bar/module1.pkl").createParentDirectories()
    val module2 = modulesDir.resolve("foo/baz/module2.pkl").createParentDirectories()

    module1.writeText(
      """
      // verify that relative import is resolved correctly
      import "../baz/module2.pkl"

      name = module2.name
      age = module2.age
      """
        .trimIndent()
    )

    module2.writeText(sourceText)

    val zipFile = tempDir.resolve("modules.zip")
    IoUtils.zipDirectory(modulesDir, zipFile)
    assertThat(zipFile).exists()
    return zipFile
  }
}
