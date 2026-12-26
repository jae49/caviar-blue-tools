package cb.core.tools.erasure.matrix

import cb.core.tools.erasure.math.GaloisField

/**
 * Matrix helpers for systematic Reed-Solomon decoding in GF(256).
 *
 * The systematic generator itself (a Cauchy/MDS `[I | parity]` matrix) is built and
 * cached in [RSMatrix]; whole-shard products use `GaloisField.multiplyRegionInto`.
 * This object provides only the two operations the decoder needs: inverting the
 * selected k×k submatrix and extracting rows from the generator.
 */
object MatrixUtils {

    /**
     * Inverts a square matrix in GF(256) using Gaussian elimination.
     *
     * @param matrix Square matrix to invert
     * @return Inverted matrix, or null if the matrix is singular
     */
    fun invertMatrix(matrix: Array<IntArray>): Array<IntArray>? {
        val n = matrix.size
        require(n > 0) { "Matrix cannot be empty" }
        require(matrix.all { it.size == n }) { "Matrix must be square" }
        
        // Create augmented matrix [A | I]
        val augmented = Array(n) { i ->
            IntArray(2 * n) { j ->
                if (j < n) {
                    matrix[i][j]
                } else {
                    if (i == j - n) 1 else 0
                }
            }
        }
        
        // Gaussian elimination with partial pivoting
        for (col in 0 until n) {
            // Find pivot
            var pivotRow = -1
            for (row in col until n) {
                if (augmented[row][col] != 0) {
                    pivotRow = row
                    break
                }
            }
            
            // Matrix is singular
            if (pivotRow == -1) {
                return null
            }
            
            // Swap rows if necessary
            if (pivotRow != col) {
                val temp = augmented[col]
                augmented[col] = augmented[pivotRow]
                augmented[pivotRow] = temp
            }
            
            // Scale pivot row (columns < col are already 0; skip entirely when pivot == 1)
            val pivotRowArr = augmented[col]
            val pivot = pivotRowArr[col]
            if (pivot != 1) {
                val pivotInv = GaloisField.inverse(pivot)
                val invRow = GaloisField.mulRow(pivotInv)
                for (j in col until 2 * n) {
                    pivotRowArr[j] = invRow[pivotRowArr[j]].toInt() and 0xFF
                }
            }
            
            // Eliminate column (columns < col in pivotRowArr are already 0)
            for (row in 0 until n) {
                if (row != col) {
                    val targetRow = augmented[row]
                    val factor = targetRow[col]
                    if (factor != 0) {
                        val factorRow = GaloisField.mulRow(factor)
                        for (j in col until 2 * n) {
                            targetRow[j] = targetRow[j] xor (factorRow[pivotRowArr[j]].toInt() and 0xFF)
                        }
                    }
                }
            }
        }
        
        // Extract the inverse matrix from the right half
        return Array(n) { i ->
            IntArray(n) { j ->
                augmented[i][j + n]
            }
        }
    }
    
    /**
     * Extracts a submatrix from the given matrix using specified row indices.
     *
     * Rows are cloned, so the returned submatrix can be freely mutated (e.g. by
     * [invertMatrix]) without affecting the shared cached generator it came from.
     *
     * @param matrix Original matrix
     * @param rowIndices List of row indices to extract
     * @return Submatrix containing only the specified rows
     */
    fun extractSubmatrix(matrix: Array<IntArray>, rowIndices: List<Int>): Array<IntArray> {
        require(rowIndices.isNotEmpty()) { "Row indices cannot be empty" }
        require(rowIndices.all { it in matrix.indices }) { "Invalid row indices" }

        return Array(rowIndices.size) { i ->
            matrix[rowIndices[i]].clone()
        }
    }
}