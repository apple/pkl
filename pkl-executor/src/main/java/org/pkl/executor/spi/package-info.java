/// **Internal** SPI for executing Pkl code with different Pkl distributions.
///
/// CAUTION: Every class X under `spi` MUST adhere to the following rules:
///
/// 1. X MUST live in a versioned subpackage (v1, v2, etc.).
/// 2. Any change made to X MUST be binary compatible.
/// 3. X MUST only use classes from its own package and Java platform packages.
@NullMarked
package org.pkl.executor.spi;

import org.jspecify.annotations.NullMarked;
