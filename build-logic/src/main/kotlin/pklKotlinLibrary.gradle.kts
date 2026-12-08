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
import org.gradle.accessors.dm.LibrariesForLibs

plugins {
  id("pklJavaLibrary")
  id("org.jetbrains.dokka")
  id("org.jetbrains.dokka-javadoc")
}

val buildInfo = project.extensions.getByType<BuildInfo>()

val libs = the<LibrariesForLibs>()

dependencies {
  // Kotlin libraries typically expose stdlib types in their public APIs.
  // Therefore, the stdlib must be available on the consumer's compile classpath,
  // and "implementation" is not sufficient.
  api(libs.kotlinStdLib)
}

// The `javadoc` task only sees Java sources, so it produces an empty `javadocJar` for Kotlin code.
// Generate the API docs with Dokka instead and publish them in the `javadocJar`.
tasks.javadoc { enabled = false }

tasks.named<Jar>("javadocJar") { from(tasks.named("dokkaGeneratePublicationJavadoc")) }
