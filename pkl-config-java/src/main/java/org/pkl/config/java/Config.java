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
package org.pkl.config.java;

import java.io.InputStream;
import java.lang.reflect.Type;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import org.pkl.config.java.mapper.ConversionException;
import org.pkl.config.java.mapper.ValueMapper;

/// A root, intermediate, or leaf node in a configuration tree.
///
/// To navigate to a child node, use [#get(String)] with the child's unqualified name.
///
/// To retrieve this node's value, use:
///
/// - [#as(Class)] for non-null types.
/// - [#asNullable(Class)] for nullable types.
/// - [#as(JavaType)] for parameterized types, such as `List<@Nullable String>`.
///
/// Whether a method can return null depends on the method and target type used. For example,
/// `asNullable(String.class)` can return `null`, while `as(JavaType.listOfNullable(String.class))`
/// can return a `List<String>` with nullable elements. These nullness rules are for static analysis
/// tools such as IntelliJ IDEA and NullAway and are not enforced at runtime.
@SuppressWarnings({"DeprecatedIsStillUsed"})
public interface Config {
  /// Returns the qualified name of this node, or the empty string if this is the root node.
  ///
  /// The qualified name is formed by joining child names using `'.'`. For example,
  /// `rootNode.get("foo").get("bar").getQualifiedName()` returns `"foo.bar"`.
  String getQualifiedName();

  /// Returns the underlying value of this node.
  ///
  /// This value is typically accessed indirectly via [#as(Class)], [#asNullable(Class)], or
  /// [#as(JavaType)].
  Object getRawValue();

  /// Returns the child node with the given unqualified name.
  ///
  /// For example, `get("foo").get("bar")` returns the child named `"bar"` of the child named
  /// `"foo"`. Passing a qualified name to this method, as in `get("foo.bar")`, is not supported.
  ///
  /// @throws NoSuchChildException if a child with the given name does not exist
  Config get(String childName);

  /// Returns this node's value as a non-null value of the given [Class].
  ///
  /// If this node's value may be `null`, use [#asNullable(Class)] instead. In a future version,
  /// this method will perform a non-null check.
  ///
  /// @throws ConversionException if the value cannot be converted to the given type
  @NullUnmarked
  <T> T as(Class<T> type);

  /// Returns this node's value as a non-null value of the given [JavaType].
  ///
  /// If this node's value may be `null`, use [#asNullable(JavaType)] instead. In a future version,
  /// this method will perform a non-null check.
  ///
  /// Use this method when converting to a parameterized type, such as `List<@Nullable String>`.
  ///
  /// @throws ConversionException if the value cannot be converted to the given type
  @NullUnmarked
  <T> T as(JavaType<T> type);

  /// Returns this node's value as a non-null value of the given [Type].
  ///
  /// If this node's value may be `null`, use [#asNullable(Type)] instead. In a future version, this
  /// method will perform a non-null check.
  ///
  /// Use this method when the target type is already available as a [Type]; otherwise, prefer
  /// [#as(Class)] or [#as(JavaType)].
  ///
  /// @throws ConversionException if the value cannot be converted to the given type
  @NullUnmarked
  <T> T as(Type type);

  /// Returns this node's value as a nullable value of the given [Class].
  ///
  /// If this node's value cannot be `null`, use [#as(Class)] instead.
  ///
  /// @throws ConversionException if the value cannot be converted to the given type
  <T> @Nullable T asNullable(Class<T> type);

  /// Returns this node's value as a nullable value of the given [Class].
  ///
  /// If this node's value cannot be `null`, use [#as(JavaType)] instead.
  ///
  /// Use this method when converting to a parameterized type, such as `List<@Nullable String>`.
  ///
  /// @throws ConversionException if the value cannot be converted to the given type
  <T> @Nullable T asNullable(JavaType<T> type);

  /// Returns this node's value as a nullable value of the given [Type].
  ///
  /// If this node's value cannot be `null`, use [#as(Type)] instead.
  ///
  /// Use this method when the target type is already available as a [Type]; otherwise, prefer
  /// [#asNullable(Class)] or [#as(JavaType)].
  ///
  /// @throws ConversionException if the value cannot be converted to the given type
  <T extends @Nullable Object> T asNullable(Type type);

  /// Decodes a config from the supplied byte array.
  ///
  /// @return the decoded config
  /// @deprecated Use `ConfigDecoderBuilder...build().decode(bytes)` instead. For a direct
  ///   equivalent, use `ConfigDecoder.preconfigured().setValueMapper(mapper).decode(bytes)`.
  @Deprecated(forRemoval = true)
  static Config fromPklBinary(byte[] bytes, ValueMapper mapper) {
    return ConfigDecoder.preconfigured().setValueMapper(mapper).decode(bytes);
  }

  /// Decodes a config from the supplied byte array using a preconfigured [ValueMapper].
  ///
  /// @return the decoded config
  /// @deprecated Use `ConfigDecoder.preconfigured().decode(bytes)` instead.
  @Deprecated(forRemoval = true)
  static Config fromPklBinary(byte[] bytes) {
    return ConfigDecoder.preconfigured().decode(bytes);
  }

  /// Decodes a config from the supplied [InputStream] using a preconfigured [ValueMapper].
  ///
  /// @return the decoded config
  /// @deprecated Use `ConfigDecoderBuilder...build().decode(inputStream)` instead. For a direct
  ///   equivalent, use `ConfigDecoder.preconfigured().setValueMapper(mapper).decode(inputStream)`.
  @Deprecated(forRemoval = true)
  static Config fromPklBinary(InputStream inputStream, ValueMapper mapper) {
    return ConfigDecoder.preconfigured().setValueMapper(mapper).decode(inputStream);
  }

  /// Decodes a config from the supplied [InputStream].
  ///
  /// @return the decoded config
  /// @deprecated Use `ConfigDecoder.preconfigured().decode(inputStream)` instead.
  @Deprecated(forRemoval = true)
  static Config fromPklBinary(InputStream inputStream) {
    return ConfigDecoder.preconfigured().decode(inputStream);
  }
}
