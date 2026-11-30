package repository

import io.zheref.bankai.core.repository.RepoSnapshot
import io.zheref.bankai.core.repository.RepoSyncError
import io.zheref.bankai.core.repository.RepositoryFlow
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

// Ported from js/test/repository.test.ts ("RepositoryFlow"), itself a port of
// RepositoryFlowTests.swift.
@OptIn(ExperimentalCoroutinesApi::class)
class RepositoryFlowTests {

    @Test
    fun testCompletesAfterTheLocalSnapshotWhenOnlyLocalIsExpected() = runTest {
        val flow = RepositoryFlow<Int>(onlyLocalExpected = true) { receiver ->
            receiver.sendLocal(1)
            receiver.sendRemote(2, "ignored")
        }

        assertEquals(listOf(Event.Local(1), Event.Complete), collect(flow))
    }

    @Test
    fun testDeliversLocalThenRemoteThenCompletes() = runTest {
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            delay(5)
            receiver.sendRemote(2, "api")
        }

        assertEquals(listOf(Event.Local(1), Event.Remote(2, "api"), Event.Complete), collect(flow))
    }

    @Test
    fun testHoldsCompletionWhileAskedTo() = runTest {
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            receiver.sendRemote(2, "api1", hold = true)
            receiver.sendRemote(3, "api2")
            receiver.sendRemote(4, "ignored")
        }

        assertEquals(
            listOf(Event.Local(1), Event.Remote(2, "api1"), Event.Remote(3, "api2"), Event.Complete),
            collect(flow)
        )
    }

    @Test
    fun testCanBeCollectedAsAFlowOfSnapshots() = runTest {
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            receiver.sendRemote(2, "api")
        }

        assertEquals(listOf(RepoSnapshot.Local(1), RepoSnapshot.Remote(2, "api")), flow.snapshots().toList())
        assertTrue(flow.hasCompleted)
    }

    @Test
    fun testThrowsAFailureOutOfTheFlow() = runTest {
        val failing = RepositoryFlow<Int> { receiver ->
            receiver.fail(RepoSyncError.FailedPulling(IllegalStateException("x")))
        }

        val error = assertFailsWith<RepoSyncError.FailedPulling> { failing.snapshots().toList() }
        assertEquals("x", error.originalError.message)
        assertTrue(failing.hasCompleted)
    }

    @Test
    fun testStopsDeliveringAfterCancel() = runTest {
        val events = mutableListOf<Int>()
        val slow = RepositoryFlow<Int> { receiver ->
            delay(5)
            receiver.sendLocal(1)
        }

        slow.onLocal { events += it }.run(this).cancel()
        advanceUntilIdle()

        assertEquals(emptyList(), events)
    }

    @Test
    fun testStoppingCollectionEarlyCancelsTheBody() = runTest {
        var reachedTheEnd = false
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            delay(1_000)
            reachedTheEnd = true
            receiver.sendRemote(2, "api")
        }

        assertEquals(RepoSnapshot.Local(1), flow.snapshots().first())
        advanceUntilIdle()

        assertFalse(reachedTheEnd)
        assertTrue(flow.hasCompleted)
    }

    @Test
    fun testRefusesASecondConsumerInsteadOfHanging() = runTest {
        val flow = RepositoryFlow<Int>(onlyLocalExpected = true) { it.sendLocal(1) }
        collect(flow)

        assertFailsWith<IllegalStateException> { flow.run(this) }
        assertFailsWith<IllegalStateException> { flow.snapshots() }
    }

    @Test
    fun testRefusesToCollectTheSameSnapshotsTwice() = runTest {
        val snapshots = RepositoryFlow<Int>(onlyLocalExpected = true) { it.sendLocal(1) }.snapshots()
        snapshots.toList()

        assertFailsWith<IllegalStateException> { snapshots.toList() }
    }

    @Test
    fun testCompletesAFlowWhoseBodyReturnsWithoutCompletingIt() = runTest {
        val flow = RepositoryFlow<Int> { receiver -> receiver.sendRemote(1, "api", hold = true) }

        assertEquals(listOf(Event.Remote(1, "api"), Event.Complete), collect(flow))
    }

    @Test
    fun testTurnsAnExceptionEscapingTheBodyIntoAFailure() = runTest {
        val flow = RepositoryFlow<Int> { throw IllegalStateException("boom") }
        val events = collect(flow)

        assertEquals(listOf("Failure"), events.kinds())
        val error = (events[0] as Event.Failure).error
        assertIs<RepoSyncError.FailedRetrieving>(error)
        assertEquals("boom", error.originalError.message)
    }

    @Test
    fun testATimeoutInsideTheBodyIsAFailureNotAHang() = runTest {
        val flow = RepositoryFlow<Int> { withTimeout(5) { delay(10) } }

        assertEquals(listOf("Failure"), collect(flow).kinds())
    }

    @Test
    fun testAnExceptionFromAHandlerIsNotReportedAsARepositoryFailure() = runTest {
        val uncaught = mutableListOf<Throwable>()
        val failures = mutableListOf<RepoSyncError>()
        val scope = CoroutineScope(
            SupervisorJob() + StandardTestDispatcher(testScheduler) +
                CoroutineExceptionHandler { _, error -> uncaught += error }
        )
        val flow = RepositoryFlow<Int>(onlyLocalExpected = true) { it.sendLocal(1) }
            .onLocal { throw RepoSyncError.FailedStoring(IllegalStateException("handler")) }
            .onFailure { failures += it }

        flow.run(scope).join()

        assertEquals(emptyList(), failures)
        assertEquals(1, uncaught.size)
        assertEquals("handler", (uncaught[0] as RepoSyncError).originalError.message)
    }

}
