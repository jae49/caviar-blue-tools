package cb.core.tools.erasure.matrix

import cb.core.tools.erasure.math.GaloisField
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.assertThrows
import kotlin.random.Random

/**
 * Tests for the live [MatrixUtils] surface: [MatrixUtils.invertMatrix] and
 * [MatrixUtils.extractSubmatrix]. (The former Vandermonde/Cauchy generators,
 * matrix-vector products, and matrix cache were removed — the systematic generator
 * lives in [RSMatrix] and whole-shard products use `GaloisField.multiplyRegionInto`.)
 */
class MatrixUtilsTest {

    // Helper: multiply two matrices in GF(256) to verify A * A^(-1) = I.
    private fun multiplyMatrices(a: Array<IntArray>, b: Array<IntArray>): Array<IntArray> {
        val rows = a.size
        val cols = b[0].size
        val common = a[0].size
        require(common == b.size) { "Matrix dimensions don't match for multiplication" }

        val result = Array(rows) { IntArray(cols) }
        for (i in 0 until rows) {
            for (j in 0 until cols) {
                var sum = 0
                for (k in 0 until common) {
                    sum = GaloisField.add(sum, GaloisField.multiply(a[i][k], b[k][j]))
                }
                result[i][j] = sum
            }
        }
        return result
    }

    private fun assertIsIdentity(m: Array<IntArray>) {
        for (i in m.indices) {
            for (j in m.indices) {
                assertEquals(if (i == j) 1 else 0, m[i][j], "Expected identity at ($i,$j)")
            }
        }
    }

    @Test
    fun `test matrix inversion with 2x2 matrix`() {
        val matrix = arrayOf(
            intArrayOf(1, 2),
            intArrayOf(3, 4)
        )
        val inverse = MatrixUtils.invertMatrix(matrix)
        assertNotNull(inverse)
        assertIsIdentity(multiplyMatrices(matrix, inverse!!))
    }

    @Test
    fun `test matrix inversion with 3x3 matrix`() {
        // A 3x3 Vandermonde-structured matrix (known invertible).
        val matrix = arrayOf(
            intArrayOf(1, 1, 1),
            intArrayOf(1, 2, GaloisField.power(2, 2)),
            intArrayOf(1, 3, GaloisField.power(3, 2))
        )
        val inverse = MatrixUtils.invertMatrix(matrix)
        assertNotNull(inverse)
        assertIsIdentity(multiplyMatrices(matrix, inverse!!))
    }

    @Test
    fun `test matrix inversion with random invertible matrices`() {
        val random = Random(42) // Fixed seed for reproducibility
        repeat(20) { test ->
            val size = random.nextInt(2, 8)
            val matrix = Array(size) { IntArray(size) }

            // Vandermonde structure with distinct evaluation points is invertible.
            val evalPoints = mutableSetOf<Int>()
            while (evalPoints.size < size) {
                evalPoints.add(random.nextInt(1, 256))
            }
            val points = evalPoints.toList()
            for (i in 0 until size) {
                for (j in 0 until size) {
                    matrix[i][j] = GaloisField.power(points[i], j)
                }
            }

            val inverse = MatrixUtils.invertMatrix(matrix)
            assertNotNull(inverse, "Matrix should be invertible (test $test, size $size)")
            assertIsIdentity(multiplyMatrices(matrix, inverse!!))
        }
    }

    @Test
    fun `test singular matrix detection`() {
        // Duplicate rows -> singular.
        val singular1 = arrayOf(
            intArrayOf(1, 2, 3),
            intArrayOf(1, 2, 3),
            intArrayOf(4, 5, 6)
        )
        assertNull(MatrixUtils.invertMatrix(singular1), "Duplicate rows should make matrix singular")

        // All-zero row -> singular.
        val singular2 = arrayOf(
            intArrayOf(1, 2, 3),
            intArrayOf(0, 0, 0),
            intArrayOf(4, 5, 6)
        )
        assertNull(MatrixUtils.invertMatrix(singular2), "All-zero row should make matrix singular")
    }

    @Test
    fun `test submatrix extraction`() {
        val matrix = arrayOf(
            intArrayOf(1, 2, 3),
            intArrayOf(4, 5, 6),
            intArrayOf(7, 8, 9),
            intArrayOf(10, 11, 12)
        )

        val submatrix = MatrixUtils.extractSubmatrix(matrix, listOf(0, 2))
        assertEquals(2, submatrix.size)
        assertArrayEquals(intArrayOf(1, 2, 3), submatrix[0])
        assertArrayEquals(intArrayOf(7, 8, 9), submatrix[1])

        // Order is preserved.
        val submatrix2 = MatrixUtils.extractSubmatrix(matrix, listOf(1, 3, 0))
        assertEquals(3, submatrix2.size)
        assertArrayEquals(intArrayOf(4, 5, 6), submatrix2[0])
        assertArrayEquals(intArrayOf(10, 11, 12), submatrix2[1])
        assertArrayEquals(intArrayOf(1, 2, 3), submatrix2[2])
    }

    @Test
    fun `test submatrix extraction edge cases`() {
        val matrix = Array(6) { i -> IntArray(4) { j -> i * 4 + j + 1 } }

        val single = MatrixUtils.extractSubmatrix(matrix, listOf(3))
        assertEquals(1, single.size)
        assertArrayEquals(intArrayOf(13, 14, 15, 16), single[0])

        // Extraction clones rows: mutating the result must not affect the source.
        single[0][0] = 999
        assertEquals(13, matrix[3][0])

        // Empty extraction is rejected.
        assertThrows<IllegalArgumentException> {
            MatrixUtils.extractSubmatrix(matrix, emptyList())
        }

        // Out-of-bounds indices are rejected.
        assertThrows<IllegalArgumentException> {
            MatrixUtils.extractSubmatrix(matrix, listOf(0, 10))
        }
    }
}
