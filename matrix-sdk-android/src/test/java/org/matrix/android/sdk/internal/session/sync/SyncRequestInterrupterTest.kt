/*
 * Copyright 2026 The Matrix.org Foundation C.I.C.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.matrix.android.sdk.internal.session.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeInstanceOf
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncRequestInterrupterTest {

    private val interrupter = SyncRequestInterrupter()

    @Test
    fun `given a pending request, when interrupting, then the request is cancelled`() = runTest {
        supervisorScope {
            val result = async { runCatching { interrupter.execute { awaitCancellation() } } }
            testScheduler.runCurrent()

            val isInterrupted = interrupter.interrupt()

            isInterrupted shouldBeEqualTo true
            result.await().exceptionOrNull() shouldBeInstanceOf CancellationException::class
        }
    }

    @Test
    fun `given a completed request, when interrupting, then nothing is interrupted`() = runTest {
        val result = interrupter.execute { "response" }

        val isInterrupted = interrupter.interrupt()

        result shouldBeEqualTo "response"
        isInterrupted shouldBeEqualTo false
    }
}
