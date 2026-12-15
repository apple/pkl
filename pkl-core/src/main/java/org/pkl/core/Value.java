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

import java.io.Serializable;

/// Java representation of a Pkl value.
///
/// The following Pkl values aren't represented as `Value` but as instances of Java standard library
/// classes:
///
/// - `pkl.base#String`: [java.lang.String]
/// - `pkl.base#Boolean`: [java.lang.Boolean]
/// - `pkl.base#Int`: [java.lang.Long]
/// - `pkl.base#Float`: [java.lang.Double]
/// - `pkl.base#List`: [java.util.List]
/// - `pkl.base#Set`: [java.util.Set]
/// - `pkl.base#Map`: [java.util.Map]
/// - `pkl.base#Listing`: [java.util.List]
/// - `pkl.base#Mapping`: [java.util.Map]
/// - `pkl.base#Regex`: [java.util.regex.Pattern]
public interface Value extends Serializable {
  /// Invokes the given visitor's visit method for this `Value`.
  void accept(ValueVisitor visitor);

  /// Invokes the given converters's convert method for this `Value`.
  <T> T accept(ValueConverter<T> converter);

  /// Returns information about the Pkl class associated with this `Value`.
  PClassInfo<?> getClassInfo();
}
