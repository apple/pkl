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

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.pkl.config.java.mapper.Types;
import org.pkl.core.Pair;

/// Represents a Java type, including fully parameterized types.
///
/// This class captures complete type information that cannot be expressed with [Class], for example
/// `List<String>` or `Result<String, @Nullable Integer>`. It is often used with
/// [Config#as(JavaType)].
///
/// A `JavaType` always represents a non-null top-level type, but its type arguments may be
/// nullable. For example, `listOfNullable(String.class)` represents `List<@Nullable String>`.
///
/// To construct a non-parameterized type, use [#of(Class)].
///
/// To construct common parameterized types, use one of:
///
/// - [#optionalOf(Class)]
/// - [#arrayOf(Class)]
/// - [#collectionOf(Class)]
/// - [#iterableOf(Class)]
/// - [#listOf(Class)]
/// - [#setOf(Class)]
/// - [#mapOf(Class, Class)]
/// - [#pairOf(Class, Class)]
///
/// Apart from `optionalOf()`, the above methods have nullable variants:
///
/// - [#arrayOfNullable(Class)]
/// - [#collectionOfNullable(Class)]
/// - [#iterableOfNullable(Class)]
/// - [#listOfNullable(Class)]
/// - [#setOfNullable(Class)]
/// - [#mapOfNullableKeys(Class, Class)]
/// - [#mapOfNullableValues(Class, Class)]
/// - [#mapOfNullableKeysAndValues(Class, Class)]
/// - [#pairOfNullableFirst(Class, Class)]
/// - [#pairOfNullableSecond(Class, Class)]
/// - [#pairOfNullableFirstAndSecond(Class, Class)]
///
/// These methods can be nested. For example, `optionalOf(listOfNullable(String.class))` represents
/// `Optional<List<@Nullable String>>`.
///
/// To construct arbitrary parameterized types, use the _super-type token_ idiom:
///
/// ```
/// class Result<T, U> {} // library or user-defined type
/// Config config = ...
/// Result<String, @Nullable Integer> result =
///     config.as(new JavaType<Result<String, @Nullable Integer>>() {});
/// ```
///
/// @param <T> the non-null type represented by this `JavaType`
public class JavaType<T> {
  private final Type type;

  /// Constructs a `JavaType` using the super-type token idiom.
  ///
  /// Subclasses must be parameterized with the desired type, for example:
  ///
  /// ```
  /// new JavaType<List<@Nullable String>>() {}
  /// ```
  ///
  /// @throws IllegalStateException if this instance is not parameterized
  protected JavaType() {
    var superclass = getClass().getGenericSuperclass();
    if (!(superclass instanceof ParameterizedType parameterizedType)) {
      throw new IllegalStateException("JavaType token must be parameterized.");
    }
    type = parameterizedType.getActualTypeArguments()[0];
  }

  private JavaType(Type type) {
    this.type = type;
  }

  /// Creates a `JavaType` for the given type.
  public static <T> JavaType<T> of(Class<T> type) {
    return new JavaType<>(type);
  }

  /// Creates a `JavaType` for the given [Type].
  ///
  /// Use this method when the target type is already available as a [Type]; otherwise, prefer
  /// [#of(Class)].
  public static <T> JavaType<T> of(Type type) {
    return new JavaType<>(type);
  }

  /// Creates an [Optional] type with the given non-null element type.
  ///
  /// For a parameterized element type, use [#optionalOf(JavaType)].
  public static <E> JavaType<Optional<E>> optionalOf(Class<E> elementType) {
    return JavaType.of(Types.optionalOf(elementType));
  }

  /// Creates an [Optional] type with the given non-null element type.
  public static <E> JavaType<Optional<E>> optionalOf(JavaType<E> elementType) {
    return JavaType.of(Types.optionalOf(elementType.type));
  }

  /// Creates a [Pair] type with the given non-null first and non-null second element types.
  ///
  /// For nullable first and/or second element types, use one of the `pairOfNullable*` methods.
  ///
  /// For parameterized element types, use [#pairOf(JavaType, JavaType)].
  public static <F, S> JavaType<Pair<F, S>> pairOf(Class<F> firstType, Class<S> secondType) {
    return JavaType.of(Types.pairOf(firstType, secondType));
  }

  /// Creates a [Pair] type with the given non-null first and non-null second element types.
  ///
  /// For nullable first and/or second element types, use one of the `pairOfNullable*` methods.
  public static <F, S> JavaType<Pair<F, S>> pairOf(JavaType<F> firstType, JavaType<S> secondType) {
    return JavaType.of(Types.pairOf(firstType.type, secondType.type));
  }

  /// Creates a [Pair] type with the given nullable first and non-null second element types.
  ///
  /// For parameterized element types, use [#pairOfNullableFirst(JavaType, JavaType)].
  public static <F, S> JavaType<Pair<@Nullable F, S>> pairOfNullableFirst(
      Class<F> firstType, Class<S> secondType) {
    return JavaType.of(Types.pairOf(firstType, secondType));
  }

  /// Creates a [Pair] type with the given nullable first and non-null second element types.
  public static <F, S> JavaType<Pair<@Nullable F, S>> pairOfNullableFirst(
      JavaType<F> firstType, JavaType<S> secondType) {
    return JavaType.of(Types.pairOf(firstType.type, secondType.type));
  }

  /// Creates a [Pair] type with the given non-null first and nullable second element types.
  ///
  /// For parameterized element types, use [#pairOfNullableSecond(JavaType, JavaType)].
  public static <F, S> JavaType<Pair<F, @Nullable S>> pairOfNullableSecond(
      Class<F> firstType, Class<S> secondType) {
    return JavaType.of(Types.pairOf(firstType, secondType));
  }

  /// Creates a [Pair] type with the given non-null first and nullable second element types.
  public static <F, S> JavaType<Pair<F, @Nullable S>> pairOfNullableSecond(
      JavaType<F> firstType, JavaType<S> secondType) {
    return JavaType.of(Types.pairOf(firstType.type, secondType.type));
  }

  /// Creates a [Pair] type with the given nullable first and nullable second element types.
  ///
  /// For parameterized element types, use [#pairOfNullableFirstAndSecond(JavaType, JavaType)].
  public static <F, S> JavaType<Pair<@Nullable F, @Nullable S>> pairOfNullableFirstAndSecond(
      Class<F> firstType, Class<S> secondType) {
    return JavaType.of(Types.pairOf(firstType, secondType));
  }

  /// Creates a [Pair] type with the given nullable first and nullable second element types.
  public static <F, S> JavaType<Pair<@Nullable F, @Nullable S>> pairOfNullableFirstAndSecond(
      JavaType<F> firstType, JavaType<S> secondType) {
    return JavaType.of(Types.pairOf(firstType.type, secondType.type));
  }

  /// Creates an array type with the given non-null element type.
  ///
  /// For a nullable element type, use [#arrayOfNullable(Class)].
  ///
  /// For a parameterized element type, use [#arrayOf(JavaType)].
  public static <E> JavaType<E[]> arrayOf(Class<E> elementType) {
    return JavaType.of(Types.arrayOf(elementType));
  }

  /// Creates an array type with the given non-null element type.
  ///
  /// For a nullable element type, use [#arrayOfNullable(JavaType)].
  public static <E> JavaType<E[]> arrayOf(JavaType<E> elementType) {
    return JavaType.of(Types.arrayOf(elementType.type));
  }

  /// Creates an array type whose element type is nullable.
  ///
  /// For a non-null element type, use [#arrayOf(Class)].
  ///
  /// For a parameterized element type, use [#arrayOfNullable(JavaType)].
  public static <E> JavaType<@Nullable E[]> arrayOfNullable(Class<E> elementType) {
    return JavaType.of(Types.arrayOf(elementType));
  }

  /// Creates an array type whose element type is nullable.
  ///
  /// For a non-null element type, use [#arrayOf(JavaType)].
  public static <E> JavaType<@Nullable E[]> arrayOfNullable(JavaType<E> elementType) {
    return JavaType.of(Types.arrayOf(elementType.type));
  }

  /// Creates an [Iterable] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#iterableOfNullable(Class)].
  ///
  /// For a parameterized element type, use [#iterableOf(JavaType)].
  public static <E> JavaType<Iterable<E>> iterableOf(Class<E> elementType) {
    return JavaType.of(Types.iterableOf(elementType));
  }

  /// Creates an [Iterable] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#iterableOfNullable(JavaType)].
  public static <E> JavaType<Iterable<E>> iterableOf(JavaType<E> elementType) {
    return JavaType.of(Types.iterableOf(elementType.type));
  }

  /// Creates an [Iterable] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#iterableOf(Class)].
  ///
  /// For a parameterized element type, use [#iterableOfNullable(JavaType)].
  public static <E> JavaType<Iterable<@Nullable E>> iterableOfNullable(Class<E> elementType) {
    return JavaType.of(Types.iterableOf(elementType));
  }

  /// Creates an [Iterable] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#iterableOf(JavaType)].
  public static <E> JavaType<Iterable<@Nullable E>> iterableOfNullable(JavaType<E> elementType) {
    return JavaType.of(Types.iterableOf(elementType.type));
  }

  /// Creates a [Collection] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#collectionOfNullable(Class)].
  ///
  /// For a parameterized element type, use [#collectionOf(JavaType)].
  public static <E> JavaType<Collection<E>> collectionOf(Class<E> elementType) {
    return JavaType.of(Types.collectionOf(elementType));
  }

  /// Creates a [Collection] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#collectionOfNullable(JavaType)].
  public static <E> JavaType<Collection<E>> collectionOf(JavaType<E> elementType) {
    return JavaType.of(Types.collectionOf(elementType.type));
  }

  /// Creates a [Collection] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#collectionOf(Class)].
  ///
  /// For a parameterized element type, use [#collectionOfNullable(JavaType)].
  public static <E> JavaType<Collection<@Nullable E>> collectionOfNullable(Class<E> elementType) {
    return JavaType.of(Types.collectionOf(elementType));
  }

  /// Creates a [Collection] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#collectionOf(JavaType)].
  public static <E> JavaType<Collection<@Nullable E>> collectionOfNullable(
      JavaType<E> elementType) {
    return JavaType.of(Types.collectionOf(elementType.type));
  }

  /// Creates a [List] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#listOfNullable(Class)].
  ///
  /// For a parameterized element type, use [#listOf(JavaType)].
  public static <E> JavaType<List<E>> listOf(Class<E> elementType) {
    return JavaType.of(Types.listOf(elementType));
  }

  /// Creates a [List] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#listOfNullable(JavaType)].
  public static <E> JavaType<List<E>> listOf(JavaType<E> elementType) {
    return JavaType.of(Types.listOf(elementType.type));
  }

  /// Creates a [List] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#listOf(Class)].
  ///
  /// For a parameterized element type, use [#listOfNullable(JavaType)].
  public static <E> JavaType<List<@Nullable E>> listOfNullable(Class<E> elementType) {
    return JavaType.of(Types.listOf(elementType));
  }

  /// Creates a [List] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#listOf(JavaType)].
  public static <E> JavaType<List<@Nullable E>> listOfNullable(JavaType<E> elementType) {
    return JavaType.of(Types.listOf(elementType.type));
  }

  /// Creates a [Set] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#setOfNullable(Class)].
  ///
  /// For a parameterized element type, use [#setOf(JavaType)].
  public static <E> JavaType<Set<E>> setOf(Class<E> elementType) {
    return JavaType.of(Types.setOf(elementType));
  }

  /// Creates a [Set] type with the given non-null element type.
  ///
  /// For a nullable element type, use [#setOfNullable(JavaType)].
  public static <E> JavaType<Set<E>> setOf(JavaType<E> elementType) {
    return JavaType.of(Types.setOf(elementType.type));
  }

  /// Creates a [Set] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#setOf(Class)].
  ///
  /// For a parameterized element type, use [#setOfNullable(JavaType)].
  public static <E> JavaType<Set<@Nullable E>> setOfNullable(Class<E> elementType) {
    return JavaType.of(Types.setOf(elementType));
  }

  /// Creates a [Set] type whose element type is nullable.
  ///
  /// For a non-null element type, use [#setOf(JavaType)].
  public static <E> JavaType<Set<@Nullable E>> setOfNullable(JavaType<E> elementType) {
    return JavaType.of(Types.setOf(elementType.type));
  }

  /// Creates a [Map] type with the given non-null key and non-null value types.
  ///
  /// For nullable keys and/or values, use one of the `mapOfNullable*` methods.
  ///
  /// For parameterized key and value types, use [#mapOf(JavaType, JavaType)].
  public static <K, V> JavaType<Map<K, V>> mapOf(Class<K> keyType, Class<V> valueType) {
    return JavaType.of(Types.mapOf(keyType, valueType));
  }

  /// Creates a [Map] type with the given non-null key and non-null value types.
  ///
  /// For nullable keys and/or values, use one of the `mapOfNullable*` methods.
  public static <K, V> JavaType<Map<K, V>> mapOf(JavaType<K> keyType, JavaType<V> valueType) {
    return JavaType.of(Types.mapOf(keyType.type, valueType.type));
  }

  /// Creates a [Map] type with the given nullable key and non-null value types.
  ///
  /// For parameterized key and value types, use [#mapOfNullableKeys(JavaType, JavaType)].
  public static <K, V> JavaType<Map<@Nullable K, V>> mapOfNullableKeys(
      Class<K> keyType, Class<V> valueType) {
    return JavaType.of(Types.mapOf(keyType, valueType));
  }

  /// Creates a [Map] type with the given nullable key and non-null value types.
  public static <K, V> JavaType<Map<@Nullable K, V>> mapOfNullableKeys(
      JavaType<K> keyType, JavaType<V> valueType) {
    return JavaType.of(Types.mapOf(keyType.type, valueType.type));
  }

  /// Creates a [Map] type with the given non-null key and nullable value types.
  ///
  /// For parameterized key and value types, use [#mapOfNullableValues(JavaType, JavaType)].
  public static <K, V> JavaType<Map<K, @Nullable V>> mapOfNullableValues(
      Class<K> keyType, Class<V> valueType) {
    return JavaType.of(Types.mapOf(keyType, valueType));
  }

  /// Creates a [Map] type with the given non-null key and nullable value types.
  public static <K, V> JavaType<Map<K, @Nullable V>> mapOfNullableValues(
      JavaType<K> keyType, JavaType<V> valueType) {
    return JavaType.of(Types.mapOf(keyType.type, valueType.type));
  }

  /// Creates a [Map] type with the given nullable key and nullable value types.
  ///
  /// For parameterized key and value types, use [#mapOfNullableKeysAndValues(JavaType, JavaType)].
  public static <K, V> JavaType<Map<@Nullable K, @Nullable V>> mapOfNullableKeysAndValues(
      Class<K> keyType, Class<V> valueType) {
    return JavaType.of(Types.mapOf(keyType, valueType));
  }

  /// Creates a [Map] type with the given nullable key and nullable value types.
  public static <K, V> JavaType<Map<@Nullable K, @Nullable V>> mapOfNullableKeysAndValues(
      JavaType<K> keyType, JavaType<V> valueType) {
    return JavaType.of(Types.mapOf(keyType.type, valueType.type));
  }

  /// Returns the underlying [Type].
  public Type getType() {
    return type;
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof JavaType<?> other)) return false;
    return type.equals(other.type);
  }

  @Override
  public int hashCode() {
    return type.hashCode();
  }

  @Override
  public String toString() {
    return type.toString();
  }
}
