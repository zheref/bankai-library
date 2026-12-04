package repository

import io.zheref.bankai.core.parity.fromDateComponents
import io.zheref.bankai.core.parity.oneDayOut
import io.zheref.bankai.core.repository.Filter
import io.zheref.bankai.core.repository.LocalDataSource
import io.zheref.bankai.core.repository.RemoteDataSource
import io.zheref.bankai.core.repository.RepoSnapshot
import io.zheref.bankai.core.repository.RepoSyncError
import io.zheref.bankai.core.repository.Repository
import io.zheref.bankai.core.repository.RepositoryFlow
import io.zheref.bankai.core.repository.Traceable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.time.Month
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// Fixtures and scenarios ported from js/test/repository.test.ts, itself a port of
// RepositoryFixtures.swift / RepositoryTests.swift.

internal data class TestObject(
    override val id: Int,
    val name: String,
    override val updatedAt: Instant? = null,
) : Traceable<Int>

internal data class TestFilter(
    override val onlyLocally: Boolean = false,
    val keywords: String? = null,
) : Filter

private fun List<TestObject>.matching(filter: TestFilter?): List<TestObject> =
    filter?.keywords?.let { keywords -> filter { it.name.contains(keywords, ignoreCase = true) } } ?: this

internal class FakeLocal(private val items: List<TestObject>) : LocalDataSource<TestObject, TestFilter> {
    val stored = mutableListOf<TestObject>()
    var prepared = 0
    override suspend fun prepare() { delay(1); prepared++ } // e.g. opening a database
    override suspend fun store(items: List<TestObject>) { stored += items }
    override suspend fun retrieve(filter: TestFilter?): List<TestObject> = items.matching(filter)
}

internal class FakeRemote(
    override val label: String,
    private val items: List<TestObject>,
) : RemoteDataSource<TestObject, TestFilter> {
    val pushed = mutableListOf<TestObject>()
    var prepared = 0
    override suspend fun prepare() { delay(1); prepared++ }
    override suspend fun pull(filter: TestFilter?): List<TestObject> {
        delay(5)
        return items.matching(filter)
    }
    override suspend fun push(items: List<TestObject>) { pushed += items }
}

internal sealed interface Event {
    data class Local<T>(val data: T) : Event
    data class Remote<T>(val data: T, val label: String?) : Event
    data class Failure(val error: RepoSyncError) : Event
    data object Complete : Event
}

internal suspend fun <T> CoroutineScope.collect(flow: RepositoryFlow<T>): List<Event> {
    val events = mutableListOf<Event>()
    flow
        .onLocal { events += Event.Local(it) }
        .onRemote { data, label -> events += Event.Remote(data, label) }
        .onFailure { events += Event.Failure(it) }
        .onCompletion { events += Event.Complete }
        .run(this)
        .join()
    return events
}

internal fun List<Event>.kinds(): List<String> = map { it::class.simpleName!! }

@OptIn(ExperimentalCoroutinesApi::class)
class RepositoryTests {

    private val baseDate = Instant.fromDateComponents(2024, Month.SEPTEMBER, 1)
    private val now = Clock.System.now()

    private fun localItems() = listOf(
        TestObject(1, "Dog"),
        TestObject(2, "Cat", now),
        TestObject(3, "Bird"),
        TestObject(4, "Fish", baseDate),
        TestObject(5, "Turtle"),
    )

    private fun remoteItems() = listOf(
        TestObject(1, "Dog1"),
        TestObject(2, "Cat1", now),
        TestObject(3, "Bird1"),
        TestObject(4, "Fish1", baseDate.oneDayOut),
        TestObject(5, "Turtle1"),
        TestObject(6, "Plant", now),
    )

    @Test
    fun testOnlyLocalFetch() = runTest {
        val flow = Repository(FakeLocal(localItems())).fetch()
        val events = collect(flow)

        assertEquals(listOf("Local", "Complete"), events.kinds())
        assertEquals(Event.Local(localItems()), events[0])
        assertTrue(flow.hasCompleted)
    }

    @Test
    fun testRegularFetchMergesARemoteByRecency() = runTest {
        val repository = Repository(FakeLocal(localItems())).addRemote(FakeRemote("api", remoteItems()))
        val events = collect(repository.fetch())

        assertEquals(listOf("Local", "Remote", "Complete"), events.kinds())
        val remote = events[1] as Event.Remote<*>
        @Suppress("UNCHECKED_CAST") val data = remote.data as List<TestObject>
        assertEquals("api", remote.label)
        assertEquals(6, data.size)
        assertEquals("Dog1", data[0].name) // no updatedAt on either side: remote wins
        assertEquals("Cat", data[1].name) // equal updatedAt: the local item is kept
        assertEquals("Fish1", data[3].name) // remote is a day newer
        assertEquals("Plant", data[5].name) // new id appended
    }

    @Test
    fun testKeepsTheLocalItemWhenItIsAtLeastAsRecent() = runTest {
        val repository = Repository(FakeLocal(listOf(TestObject(1, "local", baseDate + 10.seconds))))
            .addRemote(FakeRemote("api", listOf(TestObject(1, "remote", baseDate))))
        val events = collect(repository.fetch())

        assertEquals(Event.Remote(listOf(TestObject(1, "local", baseDate + 10.seconds)), "api"), events[1])
    }

    @Test
    fun testMultipleRemotesHoldCompletionUntilTheLast() = runTest {
        val second = remoteItems().take(5) + listOf(TestObject(6, "Plant1", now), TestObject(7, "Mushroom", now))
        val repository = Repository(FakeLocal(localItems()))
            .addRemote(FakeRemote("api1", remoteItems()))
            .addRemote(FakeRemote("api2", second))
        val events = collect(repository.fetch())

        assertEquals(listOf("Local", "Remote", "Remote", "Complete"), events.kinds())
        assertEquals(listOf("api1", "api2"), events.filterIsInstance<Event.Remote<*>>().map { it.label })
        assertEquals(7, ((events[2] as Event.Remote<*>).data as List<*>).size)
    }

    @Test
    fun testOnlyLocallySkipsTheRemotes() = runTest {
        val repository = Repository(FakeLocal(localItems())).addRemote(FakeRemote("api", remoteItems()))
        val events = collect(repository.fetch(TestFilter(onlyLocally = true, keywords = "fish")))

        assertEquals(listOf("Local", "Complete"), events.kinds())
        assertEquals(Event.Local(listOf(TestObject(4, "Fish", baseDate))), events[0])
    }

    @Test
    fun testCompletesWhenOnlyLocallyIsFalseButThereAreNoRemotes() = runTest {
        val events = collect(Repository(FakeLocal(localItems())).fetch(TestFilter(onlyLocally = false)))

        assertEquals(listOf("Local", "Complete"), events.kinds())
    }

    @Test
    fun testNeverMutatesTheListTheLocalSourceReturned() = runTest {
        val backing = localItems().toMutableList()
        val source = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = Unit
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = backing
        }
        collect(Repository(source).addRemote(FakeRemote("api", remoteItems())).fetch())

        assertEquals(localItems(), backing)
    }

    @Test
    fun testSnapshotsAreIndependentCopies() = runTest {
        val repository = Repository(FakeLocal(localItems())).addRemote(FakeRemote("api", remoteItems()))
        val events = collect(repository.fetch())

        assertEquals(localItems(), (events[0] as Event.Local<*>).data)
    }

    @Test
    fun testFailsWithFailedRetrieving() = runTest {
        val broken = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = Unit
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = throw IllegalStateException("disk")
        }
        val offline = FakeRemote("api", emptyList())
        val events = collect(Repository(broken).addRemote(offline).fetch())

        assertEquals(listOf("Failure"), events.kinds())
        val error = (events[0] as Event.Failure).error
        assertIs<RepoSyncError.FailedRetrieving>(error)
        assertEquals("disk", error.originalError.message)
    }

    @Test
    fun testFailsWithFailedPullingAndStopsTheRemainingRemotes() = runTest {
        val offline = object : RemoteDataSource<TestObject, TestFilter> {
            override val label = "offline"
            override suspend fun pull(filter: TestFilter?): List<TestObject> = throw IllegalStateException("offline")
            override suspend fun push(items: List<TestObject>) = Unit
        }
        val later = FakeRemote("later", remoteItems())
        val events = collect(Repository(FakeLocal(localItems())).addRemote(offline).addRemote(later).fetch())

        assertEquals(listOf("Local", "Failure"), events.kinds())
        val error = (events[1] as Event.Failure).error
        assertIs<RepoSyncError.FailedPulling>(error)
        assertEquals("offline", error.originalError.message)
    }

    // A remote's own timeout is a CancellationException while the fetch itself is still
    // active: it is the remote failing, not the consumer going away.
    @Test
    fun testARemoteThatTimesOutFailsWithFailedPulling() = runTest {
        val slow = remote(pull = { withTimeout(5) { delay(10); emptyList() } })
        val events = collect(Repository(FakeLocal(localItems())).addRemote(slow).fetch())

        assertEquals(listOf("Local", "Failure"), events.kinds())
        val error = (events[1] as Event.Failure).error
        assertIs<RepoSyncError.FailedPulling>(error)
        assertIs<TimeoutCancellationException>(error.originalError)
    }

    @Test
    fun testAnErrorFromASourceIsWrappedLikeAnException() = runTest {
        val unfinished = remote(pull = { TODO("pull") })
        val pulling = collect(Repository(FakeLocal(localItems())).addRemote(unfinished).fetch())

        assertEquals(listOf("Local", "Failure"), pulling.kinds())
        assertIs<NotImplementedError>(assertIs<RepoSyncError.FailedPulling>((pulling[1] as Event.Failure).error).originalError)

        val broken = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = TODO("store")
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = TODO("retrieve")
        }
        val retrieving = collect(Repository(broken).fetch())

        assertEquals(listOf("Failure"), retrieving.kinds())
        assertIs<NotImplementedError>(assertIs<RepoSyncError.FailedRetrieving>((retrieving[0] as Event.Failure).error).originalError)
    }

    @Test
    fun testSaveWrapsErrorsAndARemoteTimeout() = runTest {
        val unfinished = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = TODO("store")
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = emptyList()
        }
        val storing = assertFailsWith<RepoSyncError.FailedStoring> { Repository(unfinished).save(emptyList()) }
        assertIs<NotImplementedError>(storing.originalError)

        val todo = remote(push = { TODO("push") })
        val pushing = assertFailsWith<RepoSyncError.FailedPushing> {
            Repository(FakeLocal(emptyList())).addRemote(todo).save(emptyList())
        }
        assertIs<NotImplementedError>(pushing.originalError)

        val slow = remote(push = { withTimeout(5) { delay(10) } })
        val timedOut = assertFailsWith<RepoSyncError.FailedPushing> {
            Repository(FakeLocal(emptyList())).addRemote(slow).save(emptyList())
        }
        assertIs<TimeoutCancellationException>(timedOut.originalError)
    }

    private fun remote(
        pull: suspend () -> List<TestObject> = { emptyList() },
        push: suspend () -> Unit = {},
    ): RemoteDataSource<TestObject, TestFilter> = object : RemoteDataSource<TestObject, TestFilter> {
        override val label = "remote"
        override suspend fun pull(filter: TestFilter?): List<TestObject> = pull()
        override suspend fun push(items: List<TestObject>) = push()
    }

    // Pins save's documented cancellation semantics: nothing is rolled back. The local
    // store and the remotes already pushed stay committed, the remote being pushed sees the
    // cancellation, later remotes are never reached, and the caller gets the cancellation,
    // not a RepoSyncError.
    @Test
    fun testCancellingSaveMidPushKeepsWhatWasCommittedAndSkipsTheRest() = runTest {
        val store = FakeLocal(emptyList())
        val first = FakeRemote("first", emptyList())
        var hanging: Throwable? = null
        val stuck = remote(push = {
            try { awaitCancellation() } catch (error: Throwable) { hanging = error; throw error }
        })
        val last = FakeRemote("last", emptyList())
        val repository = Repository(store, listOf(first, stuck, last))

        var thrown: Throwable? = null
        val saving = launch {
            try { repository.save(listOf(TestObject(9, "Moss"))) } catch (error: Throwable) { thrown = error; throw error }
        }
        advanceUntilIdle()
        saving.cancelAndJoin()

        assertEquals(listOf(TestObject(9, "Moss")), store.stored)
        assertEquals(listOf(TestObject(9, "Moss")), first.pushed)
        assertIs<CancellationException>(hanging)
        assertEquals(emptyList(), last.pushed)
        assertIs<CancellationException>(thrown)
        assertTrue(saving.isCancelled)
    }

    // A source that commits atomically and returns normally although the caller was
    // cancelled meanwhile (a write in NonCancellable, say): what it committed stays, no
    // later remote is pushed, and save still ends with the caller's cancellation instead of
    // returning, whichever step saw it, the last one included.
    @Test
    fun testACancelledSavePushesToNoFurtherRemoteWhenASourceReturnsNormally() = runTest {
        val moss = listOf(TestObject(9, "Moss"))
        suspend fun committingThenCancelled(commit: () -> Unit) {
            val caller = currentCoroutineContext().job
            withContext(NonCancellable) { commit(); caller.cancel() }
        }
        suspend fun saving(repository: Repository<TestObject, TestFilter>, attemptPush: Boolean = true): Throwable? {
            var thrown: Throwable? = null
            val job = launch {
                try { repository.save(moss, attemptPush) } catch (error: Throwable) { thrown = error; throw error }
            }
            job.join()
            assertTrue(job.isCancelled)
            return thrown
        }

        // The local store returns normally after the cancellation: nothing is pushed.
        val atomicStore = object : LocalDataSource<TestObject, TestFilter> {
            val stored = mutableListOf<TestObject>()
            override suspend fun store(items: List<TestObject>) = committingThenCancelled { stored += items }
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = emptyList()
        }
        val never = FakeRemote("never", emptyList())
        assertIs<CancellationException>(saving(Repository(atomicStore, listOf(never))))
        assertEquals(moss, atomicStore.stored)
        assertEquals(emptyList(), never.pushed)
        assertIs<CancellationException>(saving(Repository(atomicStore), attemptPush = false))

        // A remote's push returns normally after the cancellation: the ones before it and
        // it stay committed, the ones after it are never pushed.
        val store = FakeLocal(emptyList())
        val first = FakeRemote("first", emptyList())
        val atomicPushes = mutableListOf<TestObject>()
        val atomic = remote(push = { committingThenCancelled { atomicPushes += moss } })
        val last = FakeRemote("last", emptyList())
        assertIs<CancellationException>(saving(Repository(store, listOf(first, atomic, last))))
        assertEquals(moss, store.stored)
        assertEquals(moss, first.pushed)
        assertEquals(moss, atomicPushes)
        assertEquals(emptyList(), last.pushed)

        // The last remote: save does not return normally either.
        assertIs<CancellationException>(saving(Repository(FakeLocal(emptyList()), listOf(atomic))))
    }

    // A save called from an already-cancelled coroutine writes nothing.
    @Test
    fun testASaveFromACancelledCoroutineStoresNothing() = runTest {
        val store = FakeLocal(emptyList())
        val api = FakeRemote("api", emptyList())
        var thrown: Throwable? = null
        val job = launch {
            currentCoroutineContext().cancel()
            try { Repository(store, listOf(api)).save(listOf(TestObject(9, "Moss"))) } catch (error: Throwable) { thrown = error; throw error }
        }
        job.join()

        assertIs<CancellationException>(thrown)
        assertEquals(emptyList(), store.stored)
        assertEquals(emptyList(), api.pushed)
    }

    // A source that turns its cancellation into an I/O failure, as a socket closed under it
    // would.
    private suspend fun closeOnCancel(): Nothing =
        try { awaitCancellation() } catch (cancelled: CancellationException) { throw IOException("socket closed") }

    private fun TestScope.reportingScope(uncaught: MutableList<Throwable>) = CoroutineScope(
        SupervisorJob() + StandardTestDispatcher(testScheduler) +
            CoroutineExceptionHandler { _, error -> uncaught += error }
    )

    // The caller is cancelled while a source answers the cancellation with an IOException:
    // save still ends with the caller's own cancellation, the source's exception rides along
    // as suppressed, and nothing reaches the parent as an uncaught failure.
    @Test
    fun testCancellingSaveEndsWithTheCancellationWhenASourceThrowsSomethingElse() = runTest {
        val closingStore = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = closeOnCancel()
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = emptyList()
        }
        val storing = Repository(closingStore)
        val pushing = Repository(FakeLocal(emptyList())).addRemote(remote(push = { closeOnCancel() }))

        for (repository in listOf(storing, pushing)) {
            val uncaught = mutableListOf<Throwable>()
            var thrown: Throwable? = null
            val saving = reportingScope(uncaught).launch {
                try { repository.save(emptyList()) } catch (error: Throwable) { thrown = error; throw error }
            }
            advanceUntilIdle()
            saving.cancelAndJoin()

            assertEquals(emptyList(), uncaught)
            assertTrue(saving.isCancelled)
            val cancellation = assertIs<CancellationException>(thrown)
            assertIs<IOException>(cancellation.suppressed.single())
        }
    }

    // The same for a fetch, at the local source and at a remote: the run ends cancelled,
    // with no failure delivered and nothing uncaught.
    @Test
    fun testCancellingAFetchStaysACancellationWhenASourceThrowsSomethingElse() = runTest {
        val closingLocal = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = Unit
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = closeOnCancel()
        }
        val retrieving = Repository(closingLocal)
        val pulling = Repository(FakeLocal(localItems())).addRemote(remote(pull = { closeOnCancel() }))

        for (repository in listOf(retrieving, pulling)) {
            val uncaught = mutableListOf<Throwable>()
            val failures = mutableListOf<RepoSyncError>()
            val fetching = repository.fetch().onFailure { failures += it }.run(reportingScope(uncaught))
            advanceUntilIdle()
            fetching.cancelAndJoin()

            assertEquals(emptyList(), uncaught)
            assertEquals(emptyList(), failures)
            assertTrue(fetching.isCancelled)
        }
    }

    // A source that returns normally, without suspending, after the collector was cancelled
    // (it ignored the cancellation, or finished an atomic step): the fetch stops there, and
    // no later remote is pulled.
    @Test
    fun testACancelledFetchPullsNoFurtherRemoteWhenASourceReturnsNormally() = runTest {
        lateinit var collecting: Job
        val pulled = mutableListOf<String>()
        fun recording(label: String, cancelling: Boolean = false) = object : RemoteDataSource<TestObject, TestFilter> {
            override val label = label
            override suspend fun pull(filter: TestFilter?): List<TestObject> {
                pulled += label
                if (cancelling) collecting.cancel()
                return emptyList()
            }
            override suspend fun push(items: List<TestObject>) = Unit
        }
        val cancellingLocal = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = Unit
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> {
                collecting.cancel()
                return localItems()
            }
        }

        val received = mutableListOf<RepoSnapshot<List<TestObject>>>()
        collecting = launch { Repository(cancellingLocal, listOf(recording("first"))).fetch().snapshots().collect { received += it } }
        collecting.join()
        assertTrue(collecting.isCancelled)
        assertEquals(emptyList(), pulled)
        assertEquals(emptyList(), received)

        collecting = launch {
            Repository(FakeLocal(localItems()), listOf(recording("first", cancelling = true), recording("second")))
                .fetch().snapshots().collect { received += it }
        }
        collecting.join()
        assertTrue(collecting.isCancelled)
        assertEquals(listOf("first"), pulled)
        assertTrue(received.none { it is RepoSnapshot.Remote })
    }

    // A fatal JVM error is never wrapped as a RepoSyncError: it propagates as it is, from
    // save and out of a fetch, at every source.
    @Test
    fun testFatalErrorsFromASourcePropagateUnwrapped() = runTest {
        class BrokenLinkage : LinkageError("linkage")

        val overflowingStore = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = throw StackOverflowError("store")
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = throw BrokenLinkage()
        }
        assertFailsWith<StackOverflowError> { Repository(overflowingStore).save(emptyList()) }
        assertFailsWith<BrokenLinkage> { Repository(overflowingStore).fetch().snapshots().toList() }

        val unlinked = remote(pull = { throw StackOverflowError("pull") }, push = { throw BrokenLinkage() })
        val repository = Repository(FakeLocal(emptyList())).addRemote(unlinked)
        assertFailsWith<BrokenLinkage> { repository.save(emptyList()) }
        assertFailsWith<StackOverflowError> { repository.fetch().snapshots().toList() }

        val uncaught = mutableListOf<Throwable>()
        val failures = mutableListOf<RepoSyncError>()
        repository.fetch().onFailure { failures += it }.run(reportingScope(uncaught)).join()
        assertEquals(emptyList(), failures)
        assertIs<StackOverflowError>(uncaught.single())
    }

    @Test
    fun testSaveStoresLocallyAndPushesUnlessToldNot() = runTest {
        val store = FakeLocal(emptyList())
        val api = FakeRemote("api", emptyList())
        val repository = Repository(store).addRemote(api)

        repository.save(listOf(TestObject(9, "Moss")))
        assertEquals(1, store.stored.size)
        assertEquals(1, api.pushed.size)

        repository.save(listOf(TestObject(10, "Fern")), attemptPush = false)
        assertEquals(2, store.stored.size)
        assertEquals(1, api.pushed.size)
    }

    @Test
    fun testSaveWrapsFailures() = runTest {
        val failing = object : LocalDataSource<TestObject, TestFilter> {
            override suspend fun store(items: List<TestObject>) = throw IllegalStateException("full")
            override suspend fun retrieve(filter: TestFilter?): List<TestObject> = emptyList()
        }
        val stored = assertFailsWith<RepoSyncError.FailedStoring> { Repository(failing).save(emptyList()) }
        assertEquals("full", stored.originalError.message)

        val rejecting = object : RemoteDataSource<TestObject, TestFilter> {
            override val label = "api"
            override suspend fun pull(filter: TestFilter?): List<TestObject> = emptyList()
            override suspend fun push(items: List<TestObject>) = throw IllegalStateException("403")
        }
        assertFailsWith<RepoSyncError.FailedPushing> {
            Repository(FakeLocal(emptyList())).addRemote(rejecting).save(emptyList())
        }
    }

    @Test
    fun testPrepareSuspendsThroughEverySource() = runTest {
        val local = FakeLocal(emptyList())
        val remote = FakeRemote("api", emptyList())
        val repository = Repository(local, listOf(remote))

        repository.prepare()

        assertEquals(1, local.prepared)
        assertEquals(1, remote.prepared)
        assertEquals(listOf<RemoteDataSource<TestObject, TestFilter>>(remote), repository.remotes)
    }

}
