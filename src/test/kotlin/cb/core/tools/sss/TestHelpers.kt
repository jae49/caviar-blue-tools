/*
 * Copyright 2025 John Engelman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package cb.core.tools.sss

import cb.core.tools.sss.models.SSSResult
import org.junit.jupiter.api.Assertions.fail

/**
 * Asserts this result is a [SSSResult.Success] and returns its value.
 *
 * Replaces the repeated `assertTrue(x is SSSResult.Success)` +
 * `(x as SSSResult.Success).value` boilerplate across the SSS test suite.
 */
fun <T> SSSResult<T>.expectSuccess(): T = when (this) {
    is SSSResult.Success -> value
    else -> fail("Expected SSSResult.Success but was: $this")
}

/**
 * Asserts this result is a [SSSResult.Failure] and returns it.
 */
fun SSSResult<*>.expectFailure(): SSSResult.Failure = when (this) {
    is SSSResult.Failure -> this
    else -> fail("Expected SSSResult.Failure but was: $this")
}
