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
// https://youtrack.jetbrains.com/issue/KTIJ-19369
import org.jetbrains.gradle.ext.ActionDelegationConfig
import org.jetbrains.gradle.ext.ActionDelegationConfig.TestRunner.PLATFORM
import org.jetbrains.gradle.ext.ProjectSettings
import org.jetbrains.gradle.ext.taskTriggers

plugins {
  id("pklAllProjects")
  id("pklGraalVm")

  alias(libs.plugins.ideaExt)
  alias(libs.plugins.jmh) apply false
}

// Publishes all publications of all projects to the Central Portal snapshots repository.
// Only available for snapshot builds; releases are published via `publishToCentralPortal`.
if (!buildInfo.isReleaseBuild) {
  val publishSnapshotsToCentralPortal =
    tasks.register("publishSnapshotsToCentralPortal") {
      group = "publishing"
      description =
        "Publishes all snapshot publications to the Central Portal snapshots repository."
    }

  subprojects {
    plugins.withType<MavenPublishPlugin> {
      publishSnapshotsToCentralPortal.configure {
        dependsOn(tasks.named("publishAllPublicationsToSonatypeSnapshotsRepository"))
      }
    }
  }
}

// Publishes all publications of all projects to the local repository `build/m2`.
val publishAllToProjectLocal =
  tasks.register("publishAllToProjectLocal") {
    group = "publishing"
    description = "Publishes all publications of all projects to the project-local repository."
  }

subprojects {
  plugins.withType<MavenPublishPlugin> {
    publishAllToProjectLocal.configure {
      dependsOn(tasks.named("publishAllPublicationsToProjectLocalRepository"))
    }
  }
}

// Zips the project-local repository into a deployment bundle for the Central Portal.
val createCentralPortalBundle =
  tasks.register<Zip>("createCentralPortalBundle") {
    group = "publishing"
    description = "Creates a Central Portal deployment bundle from the project-local repository."
    dependsOn(publishAllToProjectLocal)
    from(layout.buildDirectory.dir("m2"))
    destinationDirectory = layout.buildDirectory.dir("central-portal")
    archiveFileName = "bundle.zip"
  }

// Uploads the deployment bundle to the Central Portal Publisher API.
// The deployment is `USER_MANAGED`, meaning it must be published manually in the Portal UI.
tasks.register<PublishToCentralPortal>("publishToCentralPortal") {
  description = "Uploads a deployment bundle to the Central Portal for manual publishing."
  bundle = createCentralPortalBundle.flatMap { it.archiveFile }
  deploymentName = providers.provider { "pkl-${buildInfo.pklVersion}" }
  username = providers.gradleProperty("sonatypeUsername")
  password = providers.gradleProperty("sonatypePassword")
}

val configureLateInitAnnotation =
  tasks.register<ConfigureLateInitAnnotation>("configureLateInitAnnotation")

idea {
  project {
    this as ExtensionAware
    configure<ProjectSettings> {
      this as ExtensionAware
      configure<ActionDelegationConfig> {
        delegateBuildRunToGradle = true
        testRunner = PLATFORM
      }
      taskTriggers.afterSync(configureLateInitAnnotation)
    }
  }
}

val clean = tasks.named("clean") { delete(layout.buildDirectory) }

val printVersion = tasks.register("printVersion") { doFirst { println(buildInfo.pklVersion) } }

val message =
  """
====
Gradle version : ${gradle.gradleVersion}
Java version   : ${System.getProperty("java.version")}
isParallel     : ${gradle.startParameter.isParallelProjectExecutionEnabled}
maxWorkerCount : ${gradle.startParameter.maxWorkerCount}
Architecture   : ${buildInfo.arch}

Project Version        : ${project.version}
Pkl Version            : ${buildInfo.pklVersion}
Pkl Non-Unique Version : ${buildInfo.pklVersionNonUnique}
Git Commit ID          : ${buildInfo.commitId}
====
"""

val formattedMessage =
  message.replace("\n====", "\n" + "=".repeat(message.lines().maxByOrNull { it.length }!!.length))

logger.info(formattedMessage)
