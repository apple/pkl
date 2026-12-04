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
package org.pkl.core.runtime;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.Node;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.pkl.core.SecurityManager;
import org.pkl.core.SecurityManagerException;
import org.pkl.core.http.HttpClientException;
import org.pkl.core.packages.PackageLoadError;
import org.pkl.core.resource.Resource;
import org.pkl.core.resource.ResourceReader;
import org.pkl.core.resource.ResourceReaders;
import org.pkl.core.stdlib.VmObjectFactory;
import org.pkl.core.util.IoUtils;
import org.pkl.messaging.externalreader.ExternalReaderProcessException;

public final class ResourceManager {
  private final Map<String, ResourceReader> resourceReaders = new HashMap<>();
  private final SecurityManager securityManager;
  private final VmObjectFactory<Resource> resourceFactory;

  // cache resources indefinitely to make resource reads deterministic
  private final Map<URI, Optional<Object>> resources = new HashMap<>();

  public ResourceManager(SecurityManager securityManager, Collection<ResourceReader> readers) {
    this.securityManager = securityManager;

    for (var reader : readers) {
      resourceReaders.put(reader.getUriScheme(), reader);
    }

    resourceFactory =
        new VmObjectFactory<Resource>(BaseModule::getResourceClass)
            .addProperty("uri", resource -> resource.uri().toString())
            .addProperty("text", Resource::getText)
            .addProperty("bytes", resource -> new VmBytes(resource.bytes()));
  }

  private ResourceManager(ResourceManager other) {
    securityManager = other.securityManager;
    resourceReaders.putAll(other.resourceReaders);
    resourceFactory = other.resourceFactory;
  }

  public ResourceManager withEmptyCache() {
    return new ResourceManager(this);
  }

  @TruffleBoundary
  public ResourceReader getReader(URI resourceUri, Node readNode) {
    var reader = resourceReaders.get(resourceUri.getScheme());
    if (reader == null) {
      throw new VmExceptionBuilder()
          .withLocation(readNode)
          .evalError("noResourceReaderRegistered", resourceUri.getScheme())
          .build();
    }
    return reader;
  }

  public Optional<Object> doRead(ResourceReader reader, URI uri, @Nullable Node readNode) {
    Optional<Object> resource;
    try {
      resource = reader.read(uri);
    } catch (IOException e) {
      throw new VmExceptionBuilder()
          .evalError("ioErrorReadingResource", uri)
          .withCause(e)
          .withOptionalLocation(readNode)
          .build();
    } catch (URISyntaxException e) {
      throw new VmExceptionBuilder()
          .evalError("invalidResourceUri", uri)
          .withHint(e.getReason())
          .withOptionalLocation(readNode)
          .build();
    } catch (SecurityManagerException
        | PackageLoadError
        | HttpClientException
        | ExternalReaderProcessException e) {
      throw new VmExceptionBuilder().withCause(e).withOptionalLocation(readNode).build();
    }
    return resource;
  }

  @TruffleBoundary
  public Optional<Object> read(URI resourceUri, @Nullable Node readNode) {
    var reader = getResourceReader(resourceUri);
    URI normalizedUri;
    try {
      normalizedUri =
          IoUtils.normalizeUri(resourceUri, reader != null && reader.hasHierarchicalUris());
    } catch (ExternalReaderProcessException | IOException e) {
      throw new VmExceptionBuilder().withCause(e).withOptionalLocation(readNode).build();
    }
    return resources.computeIfAbsent(
        normalizedUri,
        (uri) -> {
          // hack: we don't want to call `checkReadResource` here for these resources because those
          // readers defer to HttpClient to do the actual checks.
          if (!(reader instanceof ResourceReaders.HttpResource)
              && !(reader instanceof ResourceReaders.HttpsResource)) {
            try {
              securityManager.checkReadResource(uri);
            } catch (SecurityManagerException e) {
              throw new VmExceptionBuilder().withCause(e).withOptionalLocation(readNode).build();
            }
          }
          if (reader == null) {
            throw new VmExceptionBuilder()
                .withOptionalLocation(readNode)
                .evalError("noResourceReaderRegistered", uri.getScheme())
                .build();
          }
          var resource = doRead(reader, uri, readNode);
          if (resource.isEmpty()) return resource;

          var res = resource.get();
          if (res instanceof String) return resource;

          if (res instanceof Resource r) {
            return Optional.of(resourceFactory.create(r));
          }

          throw new VmExceptionBuilder()
              .evalError("unsupportedResourceType", reader.getClass().getName(), res.getClass())
              .withOptionalLocation(readNode)
              .build();
        });
  }

  /**
   * Returns a {@link ResourceReader} registered to read the resource at {@code baseUri}, or {@code
   * null} if there is none.
   */
  public @Nullable ResourceReader getResourceReader(URI baseUri) {
    return resourceReaders.get(baseUri.getScheme());
  }
}
