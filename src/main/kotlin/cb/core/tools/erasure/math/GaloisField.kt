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

import java.lang.invoke.MethodHandles
import java.lang.invoke.VarHandle
import java.nio.ByteOrder
import java.util.Arrays

object GaloisField {
    private const val FIELD_SIZE = 256
    private const val PRIMITIVE_POLYNOMIAL = 0x11d  // x^8 + x^4 + x^3 + x^2 + 1
    
    private val expTable = IntArray(512)  // Extended to avoid bounds checking
    private val logTable = IntArray(FIELD_SIZE)
    private val LONG_VIEW: VarHandle =
        MethodHandles.byteArrayViewVarHandle(LongArray::class.java, ByteOrder.nativeOrder())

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
     * Returns the read-only multiplication table row for [coeff] (length 256).
     * Callers MUST NOT mutate the returned array.
     */
    internal fun mulRow(coeff: Int): ByteArray = mulTable[coeff]

    /**
     * Region multiply-overwrite: `dest[destOffset + i] = coeff * src[srcOffset + i]`
     * for `len` bytes, without reading existing [dest] contents. Ideal for the first
     * term of a linear combination into a fresh buffer.
     */
    fun multiplyRegion(
        coeff: Int,
        src: ByteArray,
        srcOffset: Int,
        dest: ByteArray,
        destOffset: Int,
        len: Int
    ) {
        if (len <= 0) return
        require(srcOffset >= 0 && srcOffset + len <= src.size) { "Source range out of bounds" }
        require(destOffset >= 0 && destOffset + len <= dest.size) { "Destination range out of bounds" }

        when (coeff) {
            0 -> Arrays.fill(dest, destOffset, destOffset + len, 0.toByte())
            1 -> System.arraycopy(src, srcOffset, dest, destOffset, len)
            else -> {
                val row = mulTable[coeff]
                if (srcOffset == 0 && destOffset == 0) {
                    for (i in 0 until len) {
                        dest[i] = row[src[i].toInt() and 0xFF]
                    }
                } else {
                    for (i in 0 until len) {
                        dest[destOffset + i] = row[src[srcOffset + i].toInt() and 0xFF]
                    }
                }
            }
        }
    }

    /**
     * Region multiply-accumulate: `dest[i] ^= coeff * src[i]` for `len` bytes,
     * using a single table lookup per byte (or 8-byte word XOR when `coeff == 1`).
     * A zero coefficient is a no-op.
     *
     * @param coeff GF(256) constant (0..255)
     * @param src source bytes
     * @param dest destination bytes (accumulated into, must be at least `len` long)
     * @param len number of bytes to process (defaults to src.size)
     */
    fun multiplyRegionInto(coeff: Int, src: ByteArray, dest: ByteArray, len: Int = src.size) {
        multiplyRegionInto(coeff, src, 0, dest, 0, len)
    }

    /**
     * Offset-aware region multiply-accumulate:
     * `dest[destOffset + i] ^= coeff * src[srcOffset + i]` for `len` bytes.
     */
    fun multiplyRegionInto(
        coeff: Int,
        src: ByteArray,
        srcOffset: Int,
        dest: ByteArray,
        destOffset: Int,
        len: Int
    ) {
        if (coeff == 0 || len <= 0) return
        require(srcOffset >= 0 && srcOffset + len <= src.size) { "Source range out of bounds" }
        require(destOffset >= 0 && destOffset + len <= dest.size) { "Destination range out of bounds" }

        if (coeff == 1) {
            var s = srcOffset
            var d = destOffset
            val sLimit8 = srcOffset + (len and 7.inv())
            while (s < sLimit8) {
                val a = LONG_VIEW.get(dest, d) as Long
                val b = LONG_VIEW.get(src, s) as Long
                LONG_VIEW.set(dest, d, a xor b)
                s += 8
                d += 8
            }
            val sEnd = srcOffset + len
            while (s < sEnd) {
                dest[d] = (dest[d].toInt() xor src[s].toInt()).toByte()
                s++
                d++
            }
            return
        }

        val row = mulTable[coeff]
        if (srcOffset == 0 && destOffset == 0) {
            for (i in 0 until len) {
                dest[i] = (dest[i].toInt() xor row[src[i].toInt() and 0xFF].toInt()).toByte()
            }
        } else {
            for (i in 0 until len) {
                dest[destOffset + i] = (dest[destOffset + i].toInt() xor row[src[srcOffset + i].toInt() and 0xFF].toInt()).toByte()
            }
        }
    }
    
    /**
     * Evaluates a polynomial at [x] over GF(256) using Horner's method with a single
     * `mulTable[x]` lookup per coefficient (no branches or log/exp indirection).
     *
     * Coefficients are little-endian: `polynomial[i]` is the coefficient of x^i,
     * so `polynomial[0]` is the constant term.
     */
    fun evaluatePolynomial(polynomial: IntArray, x: Int): Int {
        if (polynomial.isEmpty()) return 0
        if (x == 0) return polynomial[0]
        val row = mulTable[x]
        var result = 0
        for (i in polynomial.indices.reversed()) {
            result = (row[result].toInt() and 0xFF) xor polynomial[i]
        }
        return result
    }

    /**
     * Evaluates a little-endian polynomial stored inside a flat [ByteArray] slice
     * `[offset, offset + length)` at [x] using Horner's method and a pre-indexed
     * `mulTable[x]` row.
     */
    internal fun evaluateFlatPolynomial(
        coefficients: ByteArray,
        offset: Int,
        length: Int,
        x: Int
    ): Byte {
        if (length <= 0) return 0
        if (x == 0) return coefficients[offset]
        val row = mulTable[x]
        var result = 0
        for (i in (offset + length - 1) downTo offset) {
            result = (row[result].toInt() and 0xFF) xor (coefficients[i].toInt() and 0xFF)
        }
        return result.toByte()
    }
}