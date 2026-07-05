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

package cb.core.tools.erasure.math

import kotlin.system.measureTimeMillis
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Tag

@Tag("slow")
class MathBenchmark {
    
    @Test
    fun benchmarkGaloisFieldOperations() {
        val iterations = 1000000
        
        println("Galois Field Operations Benchmark")
        println("=================================")
        
        val addTime = measureTimeMillis {
            for (i in 0 until iterations) {
                val a = i % 256
                val b = (i * 7) % 256
                GaloisField.add(a, b)
            }
        }
        println("Addition: ${iterations} operations in ${addTime}ms (${iterations.toDouble() / addTime * 1000} ops/sec)")
        
        val multiplyTime = measureTimeMillis {
            for (i in 0 until iterations) {
                val a = (i % 255) + 1
                val b = ((i * 7) % 255) + 1
                GaloisField.multiply(a, b)
            }
        }
        println("Multiplication: ${iterations} operations in ${multiplyTime}ms (${iterations.toDouble() / multiplyTime * 1000} ops/sec)")
        
        val divideTime = measureTimeMillis {
            for (i in 0 until iterations) {
                val a = (i % 255) + 1
                val b = ((i * 7) % 255) + 1
                GaloisField.divide(a, b)
            }
        }
        println("Division: ${iterations} operations in ${divideTime}ms (${iterations.toDouble() / divideTime * 1000} ops/sec)")
        
        val inverseTime = measureTimeMillis {
            for (i in 0 until iterations) {
                val a = (i % 255) + 1
                GaloisField.inverse(a)
            }
        }
        println("Inverse: ${iterations} operations in ${inverseTime}ms (${iterations.toDouble() / inverseTime * 1000} ops/sec)")
    }
    
    @Test
    fun benchmarkPolynomialEvaluation() {
        println("\nPolynomial Evaluation Benchmark")
        println("===============================")

        val poly1 = IntArray(100) { (it * 3 + 7) % 256 }
        val iterations = 10000

        val evaluateTime = measureTimeMillis {
            for (i in 0 until iterations) {
                val x = (i % 255) + 1
                GaloisField.evaluatePolynomial(poly1, x)
            }
        }
        println("Polynomial evaluation (degree 100): ${iterations} operations in ${evaluateTime}ms (${iterations.toDouble() / evaluateTime * 1000} ops/sec)")
    }
}