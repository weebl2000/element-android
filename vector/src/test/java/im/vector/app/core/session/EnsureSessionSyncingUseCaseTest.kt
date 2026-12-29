/*
 * Copyright 2026 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial
 * Please see LICENSE files in the repository root for full details.
 */

package im.vector.app.core.session

import im.vector.app.core.extensions.startSyncing
import im.vector.app.test.fakes.FakeActiveSessionHolder
import im.vector.app.test.fakes.FakeContext
import io.mockk.every
import io.mockk.justRun
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.matrix.android.sdk.api.session.sync.SyncState

class EnsureSessionSyncingUseCaseTest {

    private val fakeContext = FakeContext()
    private val fakeActiveSessionHolder = FakeActiveSessionHolder()
    private val fakeSession = fakeActiveSessionHolder.fakeSession

    private val useCase = EnsureSessionSyncingUseCase(fakeContext.instance, fakeActiveSessionHolder.instance)

    @Before
    fun setup() {
        justRun { fakeSession.startSyncing(any()) }
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `given sync is not started, when execute, then sync is started`() {
        givenSyncState(SyncState.Idle)

        useCase.execute()

        verifySyncStarted(times = 1)
    }

    @Test
    fun `given sync is not started, when executeAsync, then sync is started`() {
        givenSyncState(SyncState.Idle)

        useCase.executeAsync()

        verifySyncStarted(times = 1)
    }

    @Test
    fun `given sync is running, when executeAsync, then sync is not started again`() {
        givenSyncState(SyncState.Running(afterPause = false))

        useCase.executeAsync()

        verifySyncStarted(times = 0)
    }

    @Test
    fun `given no active session, when executeAsync, then sync is not started`() {
        fakeActiveSessionHolder.givenGetSafeActiveSessionReturns(null)

        useCase.executeAsync()

        verifySyncStarted(times = 0)
    }

    private fun givenSyncState(syncState: SyncState) {
        every { fakeSession.syncService().getSyncState() } returns syncState
    }

    private fun verifySyncStarted(times: Int) {
        verify(exactly = times) { fakeSession.startSyncing(fakeContext.instance) }
    }
}
