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

package org.matrix.android.sdk.internal.session.sync.job

import android.os.Handler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.amshove.kluent.shouldBeEqualTo
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.matrix.android.sdk.api.MatrixConfiguration
import org.matrix.android.sdk.api.session.sync.SyncState
import org.matrix.android.sdk.api.session.sync.model.SyncResponse
import org.matrix.android.sdk.internal.session.sync.SyncTask
import org.matrix.android.sdk.internal.util.createUIHandler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val TIMEOUT_MS = 5_000L

@OptIn(ExperimentalCoroutinesApi::class)
class SyncThreadTest {

    private val fakeHandler = mockk<Handler>(relaxed = true)
    private val fakeSyncTask = mockk<SyncTask>()
    private val firstSyncStarted = CountDownLatch(1)
    private val finishFirstSync = CountDownLatch(1)
    private val secondSyncStarted = CountDownLatch(1)

    private lateinit var syncThread: SyncThread

    @Before
    fun setup() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        mockkStatic("org.matrix.android.sdk.internal.util.HandlerKt")
        every { createUIHandler() } returns fakeHandler
        val isFirstSync = AtomicBoolean(true)
        coEvery { fakeSyncTask.execute(any()) } coAnswers {
            if (isFirstSync.getAndSet(false)) {
                firstSyncStarted.countDown()
                finishFirstSync.await()
                SyncResponse()
            } else {
                secondSyncStarted.countDown()
                awaitCancellation()
            }
        }
        syncThread = SyncThread(
                syncTask = fakeSyncTask,
                networkConnectivityChecker = mockk(relaxed = true),
                backgroundDetectionObserver = mockk(relaxed = true),
                activeCallHandler = mockk(relaxed = true),
                lightweightSettingsStorage = mockk(relaxed = true),
                matrixConfiguration = mockk<MatrixConfiguration>(relaxed = true),
        ).apply { isDaemon = true }
    }

    @After
    fun tearDown() {
        finishFirstSync.countDown()
        syncThread.kill()
        syncThread.join(TIMEOUT_MS)
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `given sync is about to wait because it is paused, when restarting, then sync resumes`() {
        givenActionWhenStateBecomesPaused { syncThread.restart() }

        startThenPauseDuringFirstSync()

        secondSyncStarted.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) shouldBeEqualTo true
    }

    @Test
    fun `given sync is about to wait because it is paused, when killing, then the thread ends`() {
        givenActionWhenStateBecomesPaused { syncThread.kill() }

        startThenPauseDuringFirstSync()
        syncThread.join(TIMEOUT_MS)

        syncThread.isAlive shouldBeEqualTo false
        syncThread.currentState() shouldBeEqualTo SyncState.Killed
    }

    /**
     * The state is posted to the handler after the thread has decided to wait, and before it actually waits.
     */
    private fun givenActionWhenStateBecomesPaused(action: () -> Unit) {
        val isDone = AtomicBoolean(false)
        every { fakeHandler.postDelayed(any(), any()) } answers {
            if (syncThread.currentState() == SyncState.Paused && !isDone.getAndSet(true)) {
                action()
            }
            true
        }
    }

    private fun startThenPauseDuringFirstSync() {
        syncThread.start()
        firstSyncStarted.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) shouldBeEqualTo true
        syncThread.pause()
        finishFirstSync.countDown()
    }
}
