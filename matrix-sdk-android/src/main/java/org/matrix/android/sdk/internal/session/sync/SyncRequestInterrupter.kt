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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicReference

/**
 * Allows to interrupt a sync request which is waiting for the server, without cancelling the treatment of a response which has already been received.
 */
internal class SyncRequestInterrupter {

    private val currentRequest = AtomicReference<Deferred<*>?>(null)

    /**
     * Execute the request. Throws a [CancellationException] if [interrupt] is called before the request is complete.
     */
    suspend fun <T> execute(request: suspend () -> T): T = coroutineScope {
        val deferred = async { request() }
        currentRequest.set(deferred)
        try {
            deferred.await()
        } finally {
            currentRequest.set(null)
        }
    }

    /**
     * @return true if there was a request to interrupt.
     */
    fun interrupt(): Boolean {
        val request = currentRequest.getAndSet(null) ?: return false
        request.cancel(CancellationException("Sync request interrupted"))
        return true
    }
}
