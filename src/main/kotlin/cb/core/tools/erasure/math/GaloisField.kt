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

object GaloisField {
    private const val FIELD_SIZE = 256
    private const val PRIMITIVE_POLYNOMIAL = 0x11d  // x^8 + x^4 + x^3 + x^2 + 1
    
    private val expTable = IntArray(512)  // Extended to avoid bounds checking
    private val logTable = IntArray(FIELD_SIZE)

    init {
        initializeTables()
    }

    // Full 256x256 multiplication table (64 KB) built after the log/exp tables.
    // Enables single-lookup "region" multiply-add over whole byte arrays, which is
    // the core fast path for Reed-Solomon encode/decode.
    private val mulTable: Array<ByteArray> = Array(FIELD_SIZE) { a ->
        ByteArray(FIELD_SIZE) { b -> multiply(a, b).toByte() }
    }
    
    private fun initializeTables() {
        var x = 1
        for (i in 0 until 255) {
            expTable[i] = x
            logTable[x] = i
            x = x shl 1
            if (x and 0x100 != 0) {  // If bit 8 is set
                x = x xor PRIMITIVE_POLYNOMIAL
            }
        }
        
        // Extend the table to avoid modular arithmetic
        for (i in 255 until 512) {
            expTable[i] = expTable[i - 255]
        }
    }
    
    fun add(a: Int, b: Int): Int = a xor b
    
    fun subtract(a: Int, b: Int): Int = a xor b
    
    fun multiply(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return expTable[logTable[a] + logTable[b]]
    }
    
    fun divide(a: Int, b: Int): Int {
        require(b != 0) { "Division by zero in Galois field" }
        if (a == 0) return 0
        return expTable[logTable[a] - logTable[b] + 255]
    }
    
    fun power(base: Int, exponent: Int): Int {
        if (exponent == 0) return 1
        if (base == 0) return 0
        return expTable[(logTable[base] * exponent) % 255]
    }
    
    fun inverse(a: Int): Int {
        require(a != 0) { "Cannot find inverse of zero in Galois field" }
        return expTable[255 - logTable[a]]
    }
    
    fun exp(exponent: Int): Int = expTable[exponent % 255]
    
    fun log(value: Int): Int {
        require(value != 0) { "Cannot find log of zero in Galois field" }
        return logTable[value]
    }
    
    fun isValid(value: Int): Boolean = value in 0 until FIELD_SIZE

    /**
     * Region multiply-accumulate: `dest[i] ^= coeff * src[i]` for `len` bytes,
     * using a single table lookup per byte. This is the Reed-Solomon hot path —
     * it multiplies an entire shard by a field constant at once instead of doing
     * a per-byte log/exp multiply. A zero coefficient is a no-op.
     *
     * @param coeff GF(256) constant (0..255)
     * @param src source bytes
     * @param dest destination bytes (accumulated into, must be at least `len` long)
     * @param len number of bytes to process (defaults to src.size)
     */
    fun multiplyRegionInto(coeff: Int, src: ByteArray, dest: ByteArray, len: Int = src.size) {
        if (coeff == 0) return
        val row = mulTable[coeff]
        for (i in 0 until len) {
            dest[i] = (dest[i].toInt() xor row[src[i].toInt() and 0xFF].toInt()).toByte()
        }
    }
    
    /**
     * Evaluates a polynomial at [x] over GF(256) using Horner's method.
     *
     * Coefficients are little-endian: `polynomial[i]` is the coefficient of x^i,
     * so `polynomial[0]` is the constant term. Horner does one field multiply per
     * coefficient (half of the naive running-power form), which matters on the SSS
     * split hot path where this runs `totalShares * secretSize` times per split.
     */
    fun evaluatePolynomial(polynomial: IntArray, x: Int): Int {
        var result = 0
        for (i in polynomial.indices.reversed()) {
            result = add(multiply(result, x), polynomial[i])
        }
        return result
    }
}