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
package org.pkl.gradle

import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class JavaCodeGeneratorsTest : AbstractTest() {
  @Test
  fun `generate code`() {
    writeBuildFile()
    writePklFile()

    runTask("configClasses")

    val baseDir = testProjectDir.resolve("build/generated/java/foo/bar")
    val moduleFile = baseDir.resolve("Mod.java")

    assertThat(baseDir.listDirectoryEntries().map { it.fileName.toString() })
      .containsExactlyInAnyOrder("Mod.java", "package-info.java")
    assertThat(moduleFile).exists()
    assertThat(baseDir.resolve("package-info.java").readText()).contains("@NullMarked")

    val text = moduleFile.readText()

    // shading must not affect generated code
    assertThat(text).doesNotContain("org.pkl.thirdparty")

    checkTextContains(
      text,
      """
      |public final class Mod {
      |  public final @Nullable Object other;
    """,
    )

    checkTextContains(
      text,
      """
      |  public static final class Person {
      |    public final String name;
      |
      |    public final List<@Nullable Address> addresses;
    """,
    )

    checkTextContains(
      text,
      """
      |  public static final class Address {
      |    public final String street;
      |
      |    public final long zip;
    """,
    )
  }

  @Test
  fun `compile generated code`() {
    writeBuildFile()
    writePklFile()

    runTask("compileJava")

    val classesDir = testProjectDir.resolve("build/classes/java/main")
    val moduleClassFile = classesDir.resolve("foo/bar/Mod.class")
    val personClassFile = classesDir.resolve("foo/bar/Mod\$Person.class")
    val addressClassFile = classesDir.resolve("foo/bar/Mod\$Address.class")
    assertThat(moduleClassFile).exists()
    assertThat(personClassFile).exists()
    assertThat(addressClassFile).exists()
  }

  @Test
  fun `no package-info if generatePackageInfo is false`() {
    writeFile(
      "build.gradle",
      """
      plugins {
        id "java"
        id "org.pkl-lang"
      }

      repositories {
        mavenCentral()
      }

      dependencies {
        implementation "javax.inject:javax.inject:1"
        implementation "org.jspecify:jspecify:1.0.0"
      }

      pkl {
        javaCodeGenerators {
          configClasses {
            sourceModules = ["mod.pkl"]
            outputDir = file("build/generated")
            paramsAnnotation = "javax.inject.Named"
            generatePackageInfo = false
            settingsModule = "pkl:settings"
            renames = ['org': 'foo.bar']
          }
        }
      }
    """,
    )
    writePklFile()

    runTask("compileJava")

    val baseDir = testProjectDir.resolve("build/generated/java/foo/bar")
    assertThat(baseDir.listDirectoryEntries().map { it.fileName.toString() })
      .containsExactly("Mod.java")
  }

  @Test
  fun `is configuration cache compatible`() {
    writeBuildFile()
    writePklFile()

    val (firstRun, secondRun) = runTaskWithConfigurationCache("configClasses")

    assertThat(firstRun.output).contains(CONFIG_CACHE_STORED)
    assertThat(secondRun.output).contains(CONFIG_CACHE_REUSED)

    val generatedModuleFile = testProjectDir.resolve("build/generated/java/foo/bar/Mod.java")
    assertThat(generatedModuleFile).exists()
    checkTextContains(
      generatedModuleFile.readText(),
      "package foo.bar;",
      "public final class Mod {",
      "public final @Nullable Object other;",
      "public static final class Person {",
      "public final String name;",
    )
  }

  @Test
  fun `no source modules`() {
    writeFile(
      "build.gradle",
      """
      plugins {
        id "org.pkl-lang"
      }

      pkl {
        evaluators {
          evalTest {
            outputFormat = "pcf"
          }
        }
      }
    """,
    )

    val result = runTask("evalTest", true)
    assertThat(result.output).contains("No source modules specified.")
  }

  @Test
  fun `source set configured after pkl block`() {
    writeFile(
      "build.gradle",
      """
      plugins {
        id "java"
        id "org.pkl-lang"
      }

      sourceSets {
        integTest {}
      }

      repositories {
        mavenCentral()
      }

      dependencies {
        integTestImplementation "javax.inject:javax.inject:1"
        integTestImplementation "org.jspecify:jspecify:1.0.0"
      }

      pkl {
        javaCodeGenerators {
          configClasses {
            sourceModules = ["mod.pkl"]
            outputDir = file("build/generated")
            paramsAnnotation = "javax.inject.Named"
            generatePackageInfo = true
            settingsModule = "pkl:settings"
            renames = ['org': 'foo.bar']
          }
        }
      }

      pkl.javaCodeGenerators.configClasses.sourceSet = sourceSets.integTest
      """,
    )
    writePklFile()

    runTask("compileIntegTestJava")

    val classesDir = testProjectDir.resolve("build/classes/java/integTest")
    assertThat(classesDir.resolve("foo/bar/Mod.class")).exists()
  }

  private fun writeBuildFile() {
    writeFile(
      "build.gradle",
      """
      plugins {
        id "java"
        id "org.pkl-lang"
      }

      repositories {
        mavenCentral()
      }

      dependencies {
        implementation "javax.inject:javax.inject:1"
        implementation "org.jspecify:jspecify:1.0.0"
      }

      pkl {
        javaCodeGenerators {
          configClasses {
            sourceModules = ["mod.pkl"]
            outputDir = file("build/generated")
            paramsAnnotation = "javax.inject.Named"
            generatePackageInfo = true
            settingsModule = "pkl:settings"
            renames = [
              'org': 'foo.bar'
            ]
          }
        }
      }
    """,
    )
  }

  private fun writePklFile() {
    writeFile(
      "mod.pkl",
      """
        module org.mod
  
        class Person {
          name: String
          addresses: List<Address?>
        }
  
        class Address {
          street: String
          zip: Int
        }
  
        other = 42
      """,
    )
  }
}
