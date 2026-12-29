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

package org.matrix.android.sdk.internal.session.room.timeline

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.realm.ObjectChangeSet
import io.realm.RealmList
import io.realm.RealmObjectChangeListener
import io.realm.RealmQuery
import io.realm.RealmResults
import io.realm.Sort
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Test
import org.matrix.android.sdk.api.session.events.model.Event
import org.matrix.android.sdk.api.session.events.model.EventType
import org.matrix.android.sdk.api.session.room.sender.SenderInfo
import org.matrix.android.sdk.api.session.room.timeline.Timeline
import org.matrix.android.sdk.api.session.room.timeline.TimelineEvent
import org.matrix.android.sdk.api.session.room.timeline.TimelineSettings
import org.matrix.android.sdk.internal.database.mapper.TimelineEventMapper
import org.matrix.android.sdk.internal.database.model.ChunkEntity
import org.matrix.android.sdk.internal.database.model.ChunkEntityFields
import org.matrix.android.sdk.internal.database.model.TimelineEventEntity
import org.matrix.android.sdk.internal.session.room.timeline.decorator.TimelineEventDecorator

private const val A_ROOM_ID = "!room:server"
private const val A_TOKEN = "token"
private const val AN_EVENT_COUNT = 2

internal class TimelineChunkTest {

    private val timelineEventMapper = mockk<TimelineEventMapper>()
    private val paginationTask = mockk<PaginationTask>()

    @Test
    fun `given an event in the previous chunk, when rebuilding it, then only this event is updated`() = runTest {
        val previousChunkEntity = givenChunkEntity(listOf("\$prev1", "\$prev2"), nextToken = A_TOKEN)
        val chunk = createTimelineChunk(givenChunkEntity(listOf("\$live1", "\$live2"), prevToken = A_TOKEN, prevChunk = previousChunkEntity))
        chunk.loadMore(2 * AN_EVENT_COUNT, Timeline.Direction.BACKWARDS)

        val result = chunk.rebuildEvent("\$prev1", ::markAsRebuilt, searchInNext = true, searchInPrev = true)

        result shouldBeEqualTo true
        chunk.rebuiltEventIds() shouldBeEqualTo listOf("\$prev1")
    }

    @Test
    fun `given an event in the next chunk, when rebuilding it, then only this event is updated`() = runTest {
        val nextChunkEntity = givenChunkEntity(listOf("\$next1", "\$next2"), prevToken = A_TOKEN)
        val chunk = createTimelineChunk(givenChunkEntity(listOf("\$event1", "\$event2"), nextToken = A_TOKEN, nextChunk = nextChunkEntity))
        chunk.loadMore(AN_EVENT_COUNT, Timeline.Direction.BACKWARDS)
        chunk.loadMore(AN_EVENT_COUNT, Timeline.Direction.FORWARDS)

        val result = chunk.rebuildEvent("\$next2", ::markAsRebuilt, searchInNext = true, searchInPrev = true)

        result shouldBeEqualTo true
        chunk.rebuiltEventIds() shouldBeEqualTo listOf("\$next2")
    }

    @Test
    fun `given an unknown event, when rebuilding it, then nothing is updated`() = runTest {
        val chunk = createTimelineChunk(givenChunkEntity(listOf("\$live1", "\$live2")))
        chunk.loadMore(AN_EVENT_COUNT, Timeline.Direction.BACKWARDS)

        val result = chunk.rebuildEvent("\$unknown", ::markAsRebuilt, searchInNext = true, searchInPrev = true)

        result shouldBeEqualTo false
        chunk.rebuiltEventIds() shouldBeEqualTo emptyList()
    }

    @Test
    fun `given the fetched chunk is never linked, when loading more, then it fails instead of waiting forever`() = runTest {
        val chunk = createTimelineChunk(givenChunkEntity(emptyList(), prevToken = A_TOKEN))
        coEvery { paginationTask.execute(any()) } returns TokenChunkEventPersistor.Result.SUCCESS

        val result = chunk.loadMore(AN_EVENT_COUNT, Timeline.Direction.BACKWARDS)

        result shouldBeEqualTo LoadMoreResult.FAILURE
    }

    @Test
    fun `given the fetched chunk is linked, when loading more, then its events are loaded`() = runTest {
        val chunkEntity = givenChunkEntity(emptyList(), prevToken = A_TOKEN)
        val listeners = mutableListOf<RealmObjectChangeListener<ChunkEntity>>()
        every { chunkEntity.addChangeListener(capture(listeners)) } returns Unit
        val chunk = createTimelineChunk(chunkEntity)
        val previousChunkEntity = givenChunkEntity(listOf("\$prev1", "\$prev2"), nextToken = A_TOKEN)
        coEvery { paginationTask.execute(any()) } answers {
            every { chunkEntity.prevChunk } returns previousChunkEntity
            listeners.single().onChange(chunkEntity, givenPrevChunkChangeSet())
            TokenChunkEventPersistor.Result.SUCCESS
        }

        val result = chunk.loadMore(AN_EVENT_COUNT, Timeline.Direction.BACKWARDS)

        result shouldBeEqualTo LoadMoreResult.SUCCESS
        chunk.allEvents().map { it.eventId } shouldBeEqualTo listOf("\$prev1", "\$prev2")
    }

    private fun markAsRebuilt(timelineEvent: TimelineEvent) = timelineEvent.copy(ownedByThreadChunk = true)

    private fun TimelineChunk.allEvents() = builtItems(includesNext = true, includesPrev = true)

    private fun TimelineChunk.rebuiltEventIds() = allEvents().filter { it.ownedByThreadChunk }.map { it.eventId }

    private fun givenPrevChunkChangeSet() = mockk<ObjectChangeSet> {
        every { isDeleted } returns false
        every { changedFields } returns arrayOf(ChunkEntityFields.PREV_CHUNK.`$`)
        every { isFieldChanged(any()) } answers { firstArg<String>() == ChunkEntityFields.PREV_CHUNK.`$` }
    }

    /**
     * Create a chunk whose events, sorted from the newest to the oldest, are all returned by the first query. The next queries return nothing.
     */
    private fun givenChunkEntity(
            eventIds: List<String>,
            prevToken: String? = null,
            nextToken: String? = null,
            prevChunk: ChunkEntity? = null,
            nextChunk: ChunkEntity? = null,
    ): ChunkEntity {
        val entities = eventIds.mapIndexed { index, eventId -> givenTimelineEventEntity(eventId, displayIndex = eventIds.size - index) }
        val allEvents = givenRealmResults(entities)
        val noEvents = givenRealmResults(emptyList())
        val query = mockk<RealmQuery<TimelineEventEntity>>()
        every { allEvents.where() } returns query
        every { query.lessThanOrEqualTo(any(), any<Int>()) } returns query
        every { query.greaterThanOrEqualTo(any(), any<Int>()) } returns query
        every { query.sort(any<String>(), any<Sort>()) } returns query
        every { query.limit(any()) } returns query
        every { query.findAll() } returnsMany listOf(allEvents, noEvents)
        val realmList = mockk<RealmList<TimelineEventEntity>>()
        every { realmList.sort(any<String>(), any<Sort>()) } returns allEvents
        return mockk(relaxUnitFun = true) {
            every { this@mockk.prevToken } returns prevToken
            every { this@mockk.nextToken } returns nextToken
            every { this@mockk.prevChunk } returns prevChunk
            every { this@mockk.nextChunk } returns nextChunk
            every { isLastForward } returns (nextToken == null)
            every { isLastBackward } returns false
            every { timelineEvents } returns realmList
            every { identifier() } returns "${prevToken}_$nextToken"
        }
    }

    private fun givenRealmResults(entities: List<TimelineEventEntity>) = mockk<RealmResults<TimelineEventEntity>>(relaxUnitFun = true) {
        every { size } returns entities.size
        every { isEmpty() } returns entities.isEmpty()
        every { iterator() } answers { entities.toMutableList().iterator() }
        every { first(null) } returns entities.firstOrNull()
        every { last(null) } returns entities.lastOrNull()
    }

    private fun givenTimelineEventEntity(eventId: String, displayIndex: Int): TimelineEventEntity {
        val entity = TimelineEventEntity(eventId = eventId, displayIndex = displayIndex)
        every { timelineEventMapper.map(entity, any()) } returns TimelineEvent(
                root = Event(type = EventType.MESSAGE, eventId = eventId),
                localId = displayIndex.toLong(),
                eventId = eventId,
                displayIndex = displayIndex,
                senderInfo = SenderInfo(userId = "@user:server", displayName = null, isUniqueDisplayName = true, avatarUrl = null),
        )
        return entity
    }

    private fun createTimelineChunk(chunkEntity: ChunkEntity) = TimelineChunk(
            chunkEntity = chunkEntity,
            timelineSettings = TimelineSettings(initialSize = AN_EVENT_COUNT),
            roomId = A_ROOM_ID,
            timelineId = "timelineId",
            fetchThreadTimelineTask = mockk(),
            eventDecryptor = mockk(),
            paginationTask = paginationTask,
            fetchTokenAndPaginateTask = mockk(),
            timelineEventMapper = timelineEventMapper,
            uiEchoManager = null,
            threadsAwarenessHandler = mockk(),
            lightweightSettingsStorage = mockk(),
            initialEventId = null,
            onBuiltEvents = {},
            onEventsDeleted = {},
            decorator = object : TimelineEventDecorator {
                override fun decorate(timelineEvent: TimelineEvent) = timelineEvent
            },
            localEchoEventFactory = mockk(),
    )
}
