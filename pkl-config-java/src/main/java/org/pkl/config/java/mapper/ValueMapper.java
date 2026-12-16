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
package org.pkl.config.java.mapper;

import java.lang.reflect.Type;
import org.jspecify.annotations.Nullable;
import org.pkl.core.PClassInfo;

/// Automatically converts Pkl objects to Java objects. Use [ValueMapperBuilder] to create an
/// instance of this type, configured according to your needs.
public interface ValueMapper {
  /// Shorthand for `ValueMapperBuilder.preconfigured().build()`.
  static ValueMapper preconfigured() {
    return ValueMapperBuilder.preconfigured().build();
  }

  /// Converts the given Pkl value to the given Java target type. The Pkl value can be an entire
  /// [PModule] or any value contained therein. See [PClassInfo#forValue] for which Java types are
  /// used to represent Pkl values.
  ///
  /// When mapping to a generic target type, a fully parameterized type needs to be passed, e.g.
  /// `List<String>`. Parameterized type literals can be created using [Types], e.g.
  /// `Types.listOf(String.class)`.
  ///
  /// If an error occurs during conversion, or if [ValueMapper] does not know how to convert from
  /// the given Pkl value to the given target type, a [ConversionException] is thrown.
  <S, T extends @Nullable Object> T map(S value, Type targetType);

  /// Same as [#map(Object, Type)], except that the target type is narrowed from [Type] to [Class]
  /// to allow for better type inference.
  default <S, T extends @Nullable Object> T map(S value, Class<T> targetType) {
    return map(value, (Type) targetType);
  }

  /// Returns the converter with the given source and target types. Throws [ConversionException] if
  /// no such converter exists.
  <S, T extends @Nullable Object> Converter<S, T> getConverter(
      PClassInfo<S> sourceType, Type targetType);

  /// Same as [#getConverter(PClassInfo, Type)], except that the target type is narrowed from [Type]
  /// to [Class] to allow for better type inference.
  default <S, T extends @Nullable Object> Converter<S, T> getConverter(
      PClassInfo<S> sourceType, Class<T> targetType) {
    return getConverter(sourceType, (Type) targetType);
  }

  /// Returns a value mapper builder that, unless further configured, will build value mappers with
  /// the same configuration as this value mapper. In other words, this is the inverse operation of
  /// [ValueMapperBuilder#build()], except that a new builder is returned.
  ValueMapperBuilder toBuilder();
}
