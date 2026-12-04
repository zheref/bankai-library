package repository

import io.zheref.bankai.core.repository.RepoSnapshot
import io.zheref.bankai.core.repository.RepoSyncError
import io.zheref.bankai.core.repository.RepositoryFlow
import io.zheref.bankai.core.repository.SnapshotReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
        assertFalse(flow.hasCompleted) // describes run() only
    }

    @Test
    fun testThrowsAFailureOutOfTheFlow() = runTest {
        val failing = RepositoryFlow<Int> { receiver ->
            receiver.fail(RepoSyncError.FailedPulling(IllegalStateException("x")))
        }

        val error = assertFailsWith<RepoSyncError.FailedPulling> { failing.snapshots().toList() }
        assertEquals("x", error.originalError.message)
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
    }

    @Test
    fun testEveryCollectionRunsTheBodyAfresh() = runTest {
        var runs = 0
        val flow = RepositoryFlow<Int> { receiver ->
            runs++
            receiver.sendLocal(runs)
            receiver.sendRemote(runs * 10, "api")
        }
        val snapshots = flow.snapshots()

        assertEquals(listOf(RepoSnapshot.Local(1), RepoSnapshot.Remote(10, "api")), snapshots.toList())
        assertEquals(listOf(RepoSnapshot.Local(2), RepoSnapshot.Remote(20, "api")), snapshots.toList())
        assertEquals(listOf(RepoSnapshot.Local(3), RepoSnapshot.Remote(30, "api")), flow.snapshots().toList())
        assertEquals(3, runs)
    }

    @Test
    fun testRetryRunsTheBodyAgainAfterAFailure() = runTest {
        var attempts = 0
        val flow = RepositoryFlow<Int> { receiver ->
            attempts++
            receiver.sendLocal(attempts)
            if (attempts == 1) receiver.fail(RepoSyncError.FailedPulling(IllegalStateException("offline")))
            else receiver.sendRemote(attempts * 10, "api")
        }

        val snapshots = flow.snapshots().retry(1) { it is RepoSyncError.FailedPulling }.toList()

        assertEquals(2, attempts)
        assertEquals(
            listOf(RepoSnapshot.Local(1), RepoSnapshot.Local(2), RepoSnapshot.Remote(20, "api")),
            snapshots,
        )
    }

    @Test
    fun testCancellingOneCollectionLeavesAnotherRunning() = runTest {
        var runs = 0
        val flow = RepositoryFlow<Int> { receiver ->
            val run = ++runs
            receiver.sendLocal(run)
            delay(10)
            receiver.sendRemote(run * 10, "api")
        }
        val first = mutableListOf<RepoSnapshot<Int>>()
        val second = mutableListOf<RepoSnapshot<Int>>()

        val cancelled = launch { flow.snapshots().toList(first) }
        val kept = launch { flow.snapshots().toList(second) }
        advanceTimeBy(5)
        cancelled.cancel()
        kept.join()

        assertEquals(listOf<RepoSnapshot<Int>>(RepoSnapshot.Local(1)), first)
        assertEquals(listOf(RepoSnapshot.Local(2), RepoSnapshot.Remote(20, "api")), second)
        assertTrue(kept.isCompleted && !kept.isCancelled)
    }

    @Test
    fun testRunsOnceThroughTheCallbacksButSnapshotsStayCollectable() = runTest {
        val flow = RepositoryFlow<Int>(onlyLocalExpected = true) { it.sendLocal(1) }
        collect(flow)

        assertFailsWith<IllegalStateException> { flow.run(this) }
        assertEquals(listOf<RepoSnapshot<Int>>(RepoSnapshot.Local(1)), flow.snapshots().toList())
    }

    @Test
    fun testHasCompletedFollowsTheRunJob() = runTest {
        val flow = RepositoryFlow<Int>(onlyLocalExpected = true) { it.sendLocal(1) }
        assertFalse(flow.hasCompleted)

        flow.snapshots().toList()
        assertFalse(flow.hasCompleted) // a collection is not the run

        flow.run(this).join()
        assertTrue(flow.hasCompleted)
    }

    // The run's Job is cancelled before it starts collecting: nothing is delivered, and
    // the run still reads as completed.
    @Test
    fun testHasCompletedWhenTheRunIsCancelledBeforeItCollects() = runTest {
        var ran = false
        val flow = RepositoryFlow<Int> { ran = true; it.sendLocal(1) }

        val job = flow.run(this)
        job.cancel()
        job.join()

        assertFalse(ran)
        assertTrue(flow.hasCompleted)
    }

    // The terminal handlers already see the run as completed.
    @Test
    fun testHasCompletedReadsTrueInsideTheTerminalHandlers() = runTest {
        val completing = RepositoryFlow<Int>(onlyLocalExpected = true) { it.sendLocal(1) }
        var duringCompletion: Boolean? = null
        completing.onCompletion { duringCompletion = completing.hasCompleted }.run(this).join()

        val failing = RepositoryFlow<Int> { it.fail(RepoSyncError.FailedPulling(IllegalStateException("x"))) }
        var duringFailure: Boolean? = null
        failing.onFailure { duringFailure = failing.hasCompleted }.run(this).join()

        assertEquals(true, duringCompletion)
        assertEquals(true, duringFailure)
    }

    // The run's Job is cancelled while the body is running: no terminal handler is called,
    // and the run reads as completed once the job has finished.
    @Test
    fun testHasCompletedWhenTheRunIsCancelledWhileItRuns() = runTest {
        var terminal = false
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            delay(1_000)
            receiver.sendRemote(2, "api")
        }
            .onCompletion { terminal = true }
            .onFailure { terminal = true }

        val job = flow.run(this)
        advanceTimeBy(5)
        assertFalse(flow.hasCompleted)
        job.cancel()
        job.join()

        assertFalse(terminal)
        assertTrue(flow.hasCompleted)
    }

    @Test
    fun testGivingUpAfterTheLocalSnapshotCompletesWithRemotesPending() = runTest {
        var reachedTheEnd = false
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            receiver.giveUp()
            receiver.sendRemote(2, "api") // ignored: the run has completed
            delay(1_000)
            reachedTheEnd = true
        }

        assertEquals(listOf(Event.Local(1), Event.Complete), collect(flow))
        advanceUntilIdle()
        assertFalse(reachedTheEnd) // the body is cancelled once the run completes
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

    // A body that cancels its own coroutine, not the collector, and then suspends: that is
    // the body failing, so the run fails instead of leaving the collector waiting forever.
    // The timeout turns a regression into a failure instead of a hang.
    @Test
    fun testABodyThatCancelsOnlyItselfFailsTheRunInsteadOfHanging() = runTest {
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            currentCoroutineContext().cancel()
            awaitCancellation()
        }

        val received = mutableListOf<RepoSnapshot<Int>>()
        val thrown = withTimeoutOrNull(1_000) { runCatching { flow.snapshots().toList(received) }.exceptionOrNull() }
        val error = assertIs<RepoSyncError.FailedRetrieving>(thrown, "the collection hung or did not fail")
        assertIs<CancellationException>(error.originalError)
        assertEquals(listOf<RepoSnapshot<Int>>(RepoSnapshot.Local(1)), received)

        val failures = mutableListOf<RepoSyncError>()
        var duringFailure: Boolean? = null
        val job = flow.onFailure { failures += it; duringFailure = flow.hasCompleted }.run(this)
        assertTrue(withTimeoutOrNull(1_000) { job.join() } != null, "the run hung")
        assertIs<RepoSyncError.FailedRetrieving>(failures.single())
        assertEquals(true, duringFailure)
        assertFalse(job.isCancelled)
    }

    // A collector that stops early (first()) ends the run: the snapshots still buffered are
    // discarded, and a receiver the body kept ignores every later call instead of throwing
    // or piling up snapshots nobody will collect.
    @Test
    fun testStoppingEarlyDiscardsBufferedSnapshotsAndIgnoresARetainedReceiver() = runTest {
        var retained: SnapshotReceiver<Int>? = null
        val flow = RepositoryFlow<Int> { receiver ->
            retained = receiver
            receiver.sendLocal(1)
            receiver.sendRemote(2, "a", hold = true)
            receiver.sendRemote(3, "b", hold = true)
            awaitCancellation()
        }

        assertEquals(RepoSnapshot.Local(1), flow.snapshots().first())
        val receiver = assertIs<RepositoryFlow.ChannelReceiver<Int>>(retained)
        assertTrue(receiver.isDrained, "the buffered snapshots were kept")

        repeat(1_000) { receiver.sendRemote(it, "late", hold = true) }
        receiver.sendLocal(0)
        receiver.fail(RepoSyncError.FailedPulling(IllegalStateException("late")))
        receiver.giveUp()
        assertTrue(receiver.isDrained, "late sends were kept")
    }

    // Every way a collection ends leaves its channel drained.
    @Test
    fun testEveryEndOfACollectionDrainsItsChannel() = runTest {
        val receivers = mutableListOf<SnapshotReceiver<Int>>()
        val completing = RepositoryFlow<Int> { receivers += it; it.sendLocal(1); it.sendRemote(2, "a") }
        val failing = RepositoryFlow<Int> { receivers += it; it.sendLocal(1); throw IllegalStateException("x") }
        val cancelled = RepositoryFlow<Int> { receivers += it; it.sendLocal(1); awaitCancellation() }

        completing.snapshots().toList()
        assertFailsWith<RepoSyncError.FailedRetrieving> { failing.snapshots().toList() }
        val collecting = launch { cancelled.snapshots().collect {} }
        advanceUntilIdle()
        collecting.cancelAndJoin()

        assertEquals(3, receivers.size)
        for (receiver in receivers) {
            assertTrue(assertIs<RepositoryFlow.ChannelReceiver<Int>>(receiver).isDrained)
            receiver.sendRemote(9, "late", hold = true)
            assertTrue((receiver as RepositoryFlow.ChannelReceiver<Int>).isDrained)
        }
    }

    // The collector's own cancellation is still never reported as a failure, even when the
    // body answers it with another exception.
    @Test
    fun testCancellingTheCollectorIsNeverAFailure() = runTest {
        val flow = RepositoryFlow<Int> { receiver ->
            receiver.sendLocal(1)
            try { awaitCancellation() } catch (cancelled: CancellationException) { throw IllegalStateException("closed") }
        }
        val failures = mutableListOf<RepoSyncError>()
        var thrown: Throwable? = null
        val collecting = launch {
            try { flow.snapshots().collect {} } catch (error: Throwable) { thrown = error; throw error }
        }
        val running = flow.onFailure { failures += it }.run(this)
        advanceUntilIdle()
        collecting.cancelAndJoin()
        running.cancelAndJoin()

        assertIs<CancellationException>(thrown)
        assertTrue(collecting.isCancelled && running.isCancelled)
        assertEquals(emptyList(), failures)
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
