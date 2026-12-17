/*
 * Copyright © 2026 Apple Inc. and the Pkl project authors. All rights reserved.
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
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64
import java.util.UUID
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Uploads a deployment bundle to the
 * [Central Portal Publisher API](https://central.sonatype.org/publish/publish-portal-api/).
 *
 * The bundle is a zip file containing a Maven repository layout (including signatures and
 * checksums).
 */
@DisableCachingByDefault(because = "Uploads to a remote service")
abstract class PublishToCentralPortal : DefaultTask() {
  /** The zip file to upload. */
  @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val bundle: RegularFileProperty

  /** The name of the deployment, as shown in the Portal UI. */
  @get:Input abstract val deploymentName: Property<String>

  /** Either `USER_MANAGED` or `AUTOMATIC`. */
  @get:Input abstract val publishingType: Property<String>

  @get:Input abstract val uploadUrl: Property<String>

  // Credentials are deliberately not task inputs, so that they don't end up in fingerprints.
  @get:Internal abstract val username: Property<String>

  @get:Internal abstract val password: Property<String>

  init {
    group = "publishing"
    publishingType.convention("USER_MANAGED")
    uploadUrl.convention("https://central.sonatype.com/api/v1/publisher/upload")
  }

  @TaskAction
  fun publish() {
    val bundleFile = bundle.get().asFile.toPath()
    val token =
      Base64.getEncoder()
        .encodeToString("${username.get()}:${password.get()}".toByteArray(StandardCharsets.UTF_8))
    val query =
      "name=${deploymentName.get().urlEncoded()}&publishingType=${publishingType.get().urlEncoded()}"

    val boundary = "----pkl-${UUID.randomUUID()}"
    val preamble =
      "--$boundary\r\n" +
        "Content-Disposition: form-data; name=\"bundle\"; filename=\"${bundleFile.fileName}\"\r\n" +
        "Content-Type: application/octet-stream\r\n\r\n"
    val epilogue = "\r\n--$boundary--\r\n"

    val request =
      HttpRequest.newBuilder(URI.create("${uploadUrl.get()}?$query"))
        .header("Authorization", "Bearer $token")
        .header("Content-Type", "multipart/form-data; boundary=$boundary")
        // Bundles contain native executables, so uploads can take a while.
        .timeout(Duration.ofMinutes(30))
        .POST(
          BodyPublishers.concat(
            BodyPublishers.ofString(preamble),
            BodyPublishers.ofFile(bundleFile),
            BodyPublishers.ofString(epilogue),
          )
        )
        .build()

    logger.lifecycle("Uploading $bundleFile to ${uploadUrl.get()} as '${deploymentName.get()}'")
    val response =
      HttpClient.newBuilder().connectTimeout(Duration.ofMinutes(1)).build().use {
        it.send(request, HttpResponse.BodyHandlers.ofString())
      }

    if (response.statusCode() != 201) {
      throw GradleException(
        "Failed to upload deployment to Central Portal (HTTP ${response.statusCode()}): ${response.body()}"
      )
    }
    logger.lifecycle(
      """
      Uploaded deployment ${response.body().trim()}.
      Review and publish it at https://central.sonatype.com/publishing/deployments
      """
        .trimIndent()
    )
  }

  private fun String.urlEncoded() = URLEncoder.encode(this, StandardCharsets.UTF_8)
}
