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

import cb.core.tools.sss.models.SSSConfig
import cb.core.tools.sss.models.SSSResult
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Guards against the thread-unsafety of a shared, stateful [java.security.MessageDigest].
 *
 * Before the fix, [cb.core.tools.sss.models.SecretShare.computeDataHash] and
 * [cb.core.tools.sss.models.ShareMetadata.computeSecretHash] shared a single digest
 * instance in their companion objects. Concurrent splits interleaved `update`/`digest`
 * calls, corrupting integrity hashes and causing spurious verification/reconstruction
 * failures. This test exercises many concurrent split → verify → reconstruct cycles and
 * asserts every one succeeds. It fails reliably against the shared-digest version.
 */
class ConcurrencyTest {

    @Test
    fun `concurrent split and reconstruct produce no integrity failures`() {
        val sss = ShamirSecretSharing()
        val config = SSSConfig(threshold = 3, totalShares = 5)
        val threads = 16
        val iterationsPerThread = 100

        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val failures = ConcurrentLinkedQueue<String>()

        repeat(threads) { t ->
            pool.submit {
                start.await()
                repeat(iterationsPerThread) { i ->
                    val secret = "thread-$t-iter-$i-secret-payload".toByteArray()
                    when (val split = sss.split(secret, config)) {
                        is SSSResult.Success -> {
                            val shares = split.value.shares
                            // Every share's integrity hash must verify.
                            if (shares.any { !it.verifyIntegrity() }) {
                                failures.add("thread $t iter $i: integrity check failed")
                                return@repeat
                            }
                            when (val recon = sss.reconstruct(shares.take(3))) {
                                is SSSResult.Success ->
                                    if (!recon.value.contentEquals(secret)) {
                                        failures.add("thread $t iter $i: reconstructed mismatch")
                                    }
                                else -> failures.add("thread $t iter $i: reconstruct failed: $recon")
                            }
                        }
                        else -> failures.add("thread $t iter $i: split failed: $split")
                    }
                }
            }
        }

        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS), "concurrent workload did not finish in time")
        assertEquals(emptyList<String>(), failures.toList(), "concurrent integrity/reconstruction failures")
    }
}
