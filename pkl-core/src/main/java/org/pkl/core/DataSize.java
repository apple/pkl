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
package org.pkl.core;

import static org.pkl.core.DataSizeUnit.*;

import java.io.Serial;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.pkl.core.util.MathUtils;

/// Java representation of a `pkl.base#DataSize` value.
public final class DataSize implements Value {
  @Serial private static final long serialVersionUID = 0L;

  private final double value;
  private final DataSizeUnit unit;

  /// Constructs a new data size with the given value and unit.
  public DataSize(double value, DataSizeUnit unit) {
    this.value = value;
    this.unit = Objects.requireNonNull(unit, "unit");
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#BYTES].
  public static DataSize ofBytes(double value) {
    return new DataSize(value, BYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#KILOBYTES].
  public static DataSize ofKilobytes(double value) {
    return new DataSize(value, KILOBYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#KIBIBYTES].
  public static DataSize ofKibibytes(double value) {
    return new DataSize(value, KIBIBYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#MEGABYTES].
  public static DataSize ofMegabytes(double value) {
    return new DataSize(value, MEGABYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#MEBIBYTES].
  public static DataSize ofMebibytes(double value) {
    return new DataSize(value, MEBIBYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#GIGABYTES].
  public static DataSize ofGigabytes(double value) {
    return new DataSize(value, GIGABYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#GIBIBYTES].
  public static DataSize ofGibibytes(double value) {
    return new DataSize(value, GIBIBYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#TERABYTES].
  public static DataSize ofTerabytes(double value) {
    return new DataSize(value, TERABYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#TEBIBYTES].
  public static DataSize ofTebibytes(double value) {
    return new DataSize(value, TEBIBYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#PETABYTES].
  public static DataSize ofPetabytes(double value) {
    return new DataSize(value, PETABYTES);
  }

  /// Constructs a new data size with the given value and unit [DataSizeUnit#PEBIBYTES].
  public static DataSize ofPebibytes(double value) {
    return new DataSize(value, PEBIBYTES);
  }

  /// Returns the value of this data size. The value is relative to the unit and may be negative.
  public double getValue() {
    return value;
  }

  /// Returns the unit of this data size.
  public DataSizeUnit getUnit() {
    return unit;
  }

  /// Returns the value of this data size measured in [DataSizeUnit#BYTES].
  public double inBytes() {
    return convertValueTo(BYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#KILOBYTES].
  public double inKilobytes() {
    return convertValueTo(KILOBYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#KIBIBYTES].
  public double inKibibytes() {
    return convertValueTo(KIBIBYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#MEGABYTES].
  public double inMegabytes() {
    return convertValueTo(MEGABYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#MEBIBYTES].
  public double inMebibytes() {
    return convertValueTo(MEBIBYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#GIGABYTES].
  public double inGigabytes() {
    return convertValueTo(GIGABYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#GIBIBYTES].
  public double inGibibytes() {
    return convertValueTo(GIBIBYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#TERABYTES].
  public double inTerabytes() {
    return convertValueTo(TERABYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#TEBIBYTES].
  public double inTebibytes() {
    return convertValueTo(TEBIBYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#PETABYTES].
  public double inPetabytes() {
    return convertValueTo(PETABYTES);
  }

  /// Returns the value of this data size measured in [DataSizeUnit#PEBIBYTES].
  public double inPebibytes() {
    return convertValueTo(PEBIBYTES);
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#BYTES].
  public long inWholeBytes() {
    return Math.round(inBytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#KILOBYTES].
  public long inWholeKilobytes() {
    return Math.round(inKilobytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#KIBIBYTES].
  public long inWholeKibibytes() {
    return Math.round(inKibibytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#MEGABYTES].
  public long inWholeMegabytes() {
    return Math.round(inMegabytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#MEBIBYTES].
  public long inWholeMebibytes() {
    return Math.round(inMebibytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#GIGABYTES].
  public long inWholeGigabytes() {
    return Math.round(inGigabytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#GIBIBYTES].
  public long inWholeGibibytes() {
    return Math.round(inGibibytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#TERABYTES].
  public long inWholeTerabytes() {
    return Math.round(inTerabytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#TEBIBYTES].
  public long inWholeTebibytes() {
    return Math.round(inTebibytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#PETABYTES].
  public long inWholePetabytes() {
    return Math.round(inPetabytes());
  }

  /// Returns the value of this data size measured in whole [DataSizeUnit#PEBIBYTES].
  public long inWholePebibytes() {
    return Math.round(inPebibytes());
  }

  /// Returns a new data size with the given unit and this value converted to the given unit.
  public DataSize convertTo(DataSizeUnit other) {
    return new DataSize(convertValueTo(other), other);
  }

  /// Returns the value of this data size converted to the given unit.
  public double convertValueTo(DataSizeUnit other) {
    return value * unit.getBytes() / other.getBytes();
  }

  /// {@inheritDoc}
  @Override
  public void accept(ValueVisitor visitor) {
    visitor.visitDataSize(this);
  }

  /// {@inheritDoc}
  @Override
  public <T> T accept(ValueConverter<T> converter) {
    return converter.convertDataSize(this);
  }

  /// {@inheritDoc}
  @Override
  public PClassInfo<?> getClassInfo() {
    return PClassInfo.DataSize;
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof DataSize other)) return false;
    return convertValueTo(DataSizeUnit.BYTES) == other.convertValueTo(DataSizeUnit.BYTES);
  }

  @Override
  public int hashCode() {
    // adding 0.0 normalizes -0.0 to 0.0, because -0.0 == 0.0 but their hash codes differ
    return Double.hashCode(convertValueTo(DataSizeUnit.BYTES) + 0.0);
  }

  @Override
  public String toString() {
    return MathUtils.isMathematicalIntegerFittingLong(value)
        ? (long) value + "." + unit
        : value + "." + unit;
  }
}
