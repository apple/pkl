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

import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/// Evaluates a Pkl module through different modes of evaluation. Throws [VmEvalException] if an
/// error occurs during evaluation.
///
/// Evaluated modules, and modules imported by them, are cached based on their origin. This is
/// important to guarantee consistent evaluation results, for example when the same module is used
/// by multiple other modules. To reset the cache, [#close()] the current instance and create a new
/// one.
///
/// Construct an evaluator through [EvaluatorBuilder].
@SuppressWarnings("unused")
public interface Evaluator extends AutoCloseable {

  /// Shorthand for `EvaluatorBuilder.preconfigured().build()`.
  static Evaluator preconfigured() {
    return EvaluatorBuilder.preconfigured().build();
  }

  /// Evaluates the module, returning the Java representation of the module object.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  PModule evaluate(ModuleSource moduleSource);

  /// Evaluates a module's `output.text` property.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  String evaluateOutputText(ModuleSource moduleSource);

  /// Evaluates a module's `output.bytes` property.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  /// @since 0.29.0
  byte[] evaluateOutputBytes(ModuleSource moduleSource);

  /// Evaluates a module's `output.value` property.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  Object evaluateOutputValue(ModuleSource moduleSource);

  /// Evaluates a module's `output.files` property.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  Map<String, FileOutput> evaluateOutputFiles(ModuleSource moduleSource);

  /// Evaluates the Pkl expression represented as `expression`, returning the Java representation of
  /// the result.
  ///
  /// The following table describes how Pkl types are represented in Java:
  ///
  /// | Pkl type       | Java type                                       |
  /// | -------------- | ----------------------------------------------- |
  /// | Null           | [PNull]                                         |
  /// | String         | [String]                                        |
  /// | Boolean        | [Boolean]                                       |
  /// | Int            | [Long]                                          |
  /// | Float          | [Double]                                        |
  /// | Typed, Dynamic | [PObject] ([PModule] if the object is a module) |
  /// | Mapping, Map   | [Map]                                           |
  /// | Listing, List  | [java.util.List]                                |
  /// | Set            | [java.util.Set]                                 |
  /// | Pair           | [Pair]                                          |
  /// | Regex          | [java.util.regex.Pattern]                       |
  /// | DataSize       | [DataSize]                                      |
  /// | Duration       | [Duration]                                      |
  /// | Class          | [PClass]                                        |
  /// | TypeAlias      | [TypeAlias]                                     |
  /// | Bytes          | `byte[]`                                        |
  ///
  /// The following Pkl types have no Java representation, and an error is thrown if an expression
  /// computes to a value of these types:
  ///
  /// - IntSeq
  /// - Function
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  Object evaluateExpression(ModuleSource moduleSource, String expression);

  /// Evaluates the Pkl expression represented as `expression`, returning a byte array of the
  /// `pkl-binary`-encoded representation of the result.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  byte[] evaluateExpressionPklBinary(ModuleSource moduleSource, String expression);

  /// Evaluates the Pkl expression, returning the stringified result.
  ///
  /// This is equivalent to wrapping the expression with `.toString()`
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  String evaluateExpressionString(ModuleSource moduleSource, String expression);

  /// Evaluates the module's schema, which describes the properties, methods, and classes of a
  /// module.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  ModuleSchema evaluateSchema(ModuleSource moduleSource);

  /// Evaluates the module's `output.value` property, and validates that its type matches the
  /// provided class info.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  <T> T evaluateOutputValueAs(ModuleSource moduleSource, PClassInfo<T> classInfo);

  /// Runs tests within the module, and returns the test results.
  ///
  /// This requires that the target module be a test module; it must either amend or extend module
  /// `"pkl:test"`. Otherwise, a type mismatch error is thrown.
  ///
  /// This method will write possibly `pkl-expected.pcf` and `pkl-actual.pcf` files as a sibling of
  /// the test module. The `overwrite` parameter causes the evaluator to overwrite
  /// `pkl-expected.pkl` files if they currently exist.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  TestResults evaluateTest(ModuleSource moduleSource, boolean overwrite);

  /// Parses the command module into a spec that describes the CLI options and subcommands.
  ///
  /// This requires that the target module be a `"pkl:Command"` instance.
  ///
  /// Unlike other evaluator methods, the resulting [CommandSpec] must be handled in a closure. This
  /// is because specs must be applied to parsed CLI options to produce command state that is
  /// eventually evaluated, which must happen in the active context of an evaluator.
  ///
  /// @throws PklException if an error occurs during evaluation
  /// @throws IllegalStateException if this evaluator has already been closed
  void evaluateCommand(
      ModuleSource moduleSource,
      Set<String> reservedFlagNames,
      Set<String> reservedFlagShortNames,
      Consumer<CommandSpec> run);

  /// Releases all resources held by this evaluator. If an `evaluate` method is currently executing,
  /// this method blocks until cancellation of that execution has completed.
  ///
  /// Once an evaluator has been closed, it can no longer be used, and calling `evaluate` methods
  /// will throw [IllegalStateException]. However, objects previously returned by `evaluate` methods
  /// remain valid.
  @Override
  void close();
}
