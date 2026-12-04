package io.zheref.bankai.core.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A repository failure, naming the step that failed and carrying the [originalError]
 * (also its [cause]).
 */
public sealed class RepoSyncError(
    step: String,
    public val originalError: Throwable,
) : Exception("$step: ${originalError.message}", originalError) {
    /** The local source failed to store. */
    public class FailedStoring(originalError: Throwable) : RepoSyncError("failedStoring", originalError)

    /** A remote failed to push. */
    public class FailedPushing(originalError: Throwable) : RepoSyncError("failedPushing", originalError)

    /** The local source failed to retrieve, or the flow's body threw. */
    public class FailedRetrieving(originalError: Throwable) : RepoSyncError("failedRetrieving", originalError)

    /** A remote failed to pull. */
    public class FailedPulling(originalError: Throwable) : RepoSyncError("failedPulling", originalError)
}

/**
 * One snapshot of the data a [RepositoryFlow] delivers.
 */
public sealed interface RepoSnapshot<out T> {
    public val data: T

    /** What the local source held. */
    public data class Local<out T>(override val data: T) : RepoSnapshot<T>

    /** The data after merging the remote labelled [remote]. */
    public data class Remote<out T>(override val data: T, val remote: String? = null) : RepoSnapshot<T>
}

/**
 * The sending side of one run of a [RepositoryFlow], handed to the flow's body. Every
 * call after that run has completed or failed, or after its collection has ended (the
 * collector was cancelled or stopped early, as `first()` does), is ignored: it neither
 * throws nor keeps the data, so a body may keep its receiver past the run. Safe to call
 * from any thread.
 */
public interface SnapshotReceiver<in T> {
    /** Sends a local snapshot. Completes the run when only a local snapshot is expected. */
    public fun sendLocal(data: T)

    /** Sends a remote snapshot [from] the named remote. Completes the run unless [hold]. */
    public fun sendRemote(data: T, from: String? = null, hold: Boolean = false)

    /** Completes the run without another snapshot, even with remotes still pending. */
    public fun giveUp()

    /** Fails the run with [error]. */
    public fun fail(error: RepoSyncError)
}

/**
 * A cold flow of snapshots over time: a local snapshot, then zero or more remote
 * snapshots, then completion or failure. Nothing runs until it is consumed, in one of
 * two ways:
 *
 * - [snapshots], a cold [Flow]. Every collection runs the [body] afresh and
 *   independently, with its own [SnapshotReceiver], so `retry`, `repeatWhen` or a
 *   restarted `shareIn` fetch again, and cancelling one collection leaves the others
 *   running. A collection completes when its run completes and throws the
 *   [RepoSyncError] when it fails.
 * - [run] in a [CoroutineScope]: a thin callback adapter over one collection of
 *   [snapshots], delivering to the [onLocal], [onRemote], [onFailure] and
 *   [onCompletion] handlers (register them before calling [run]). [run] can be called
 *   once, and [hasCompleted] describes that run only; collect [snapshots] for more.
 *
 * In each collection the [body] runs in the collector's coroutine scope. It is cancelled
 * when the collector stops (or its [Job] is cancelled) and once its run has completed or
 * failed, and **the collector waits for it to finish**. So the body must be cooperative
 * with cancellation: suspend through cancellable calls, check `ensureActive()` in long
 * loops and wrap blocking I/O in `runInterruptible`; a body that ignores cancellation
 * holds its collector until it returns. A body that returns without completing its run
 * completes it, and an exception escaping the body fails it with
 * [RepoSyncError.FailedRetrieving] (or with the [RepoSyncError] it threw), except a
 * fatal JVM error (a [VirtualMachineError], a [ThreadDeath] or a [LinkageError]), which
 * is not wrapped and propagates out of the collection as it is.
 *
 * Whether a [kotlinx.coroutines.CancellationException] escaping the body is a failure is
 * decided by the collection, not by the exception's type: when the collector was
 * cancelled, the collection ends with the collector's own cancellation and nothing is
 * reported; while the collection is still active (a body that cancelled only its own
 * coroutine, or a timeout of its own) it fails the run with
 * [RepoSyncError.FailedRetrieving].
 *
 * @property onlyLocalExpected Whether a run completes right after its local snapshot.
 */
public class RepositoryFlow<T>(
    public val onlyLocalExpected: Boolean = false,
    private val body: suspend (SnapshotReceiver<T>) -> Unit,
) {
    private val ran = AtomicBoolean(false)

    @Volatile
    private var runCompleted = false

    @Volatile
    private var yieldLocal: (T) -> Unit = {}

    @Volatile
    private var yieldRemote: (T, String?) -> Unit = { _, _ -> }

    @Volatile
    private var yieldFailure: (RepoSyncError) -> Unit = {}

    @Volatile
    private var yieldCompletion: () -> Unit = {}

    /**
     * Whether the run that [run] started has ended. It turns `true` when the run completes
     * or fails, before the [onCompletion] or [onFailure] handler is called (so it reads
     * `true` inside them), and, when the returned [Job] is cancelled before or during the
     * run, once that job has finished. `false` before [run] is called. Collections of
     * [snapshots] do not change it. Safe to read from any thread.
     */
    public val hasCompleted: Boolean get() = runCompleted

    /** Handles the local snapshot when consumed with [run]. */
    public fun onLocal(handler: (T) -> Unit): RepositoryFlow<T> = apply { yieldLocal = handler }

    /** Handles each remote snapshot, with the remote's label, when consumed with [run]. */
    public fun onRemote(handler: (T, String?) -> Unit): RepositoryFlow<T> = apply { yieldRemote = handler }

    /** Handles the failure when consumed with [run]. */
    public fun onFailure(handler: (RepoSyncError) -> Unit): RepositoryFlow<T> = apply { yieldFailure = handler }

    /** Handles the completion when consumed with [run]. */
    public fun onCompletion(handler: () -> Unit): RepositoryFlow<T> = apply { yieldCompletion = handler }

    /**
     * Collects [snapshots] once in [scope], delivering to the `on…` handlers. Cancel the
     * returned [Job] to stop it: no handler is called after that.
     *
     * An exception thrown by a handler is never reported to [onFailure]; it fails the
     * job and reaches [scope]'s exception handling like any other uncaught exception.
     *
     * @throws IllegalStateException when [run] has already been called on this flow.
     */
    public fun run(scope: CoroutineScope): Job {
        check(ran.compareAndSet(false, true)) { ALREADY_RAN }
        val job = scope.launch {
            var failed = false
            snapshots()
                .catch { error ->
                    if (error !is RepoSyncError) throw error
                    failed = true
                    runCompleted = true // before the handler, which may read it
                    yieldFailure(error)
                }
                .collect { snapshot ->
                    when (snapshot) {
                        is RepoSnapshot.Local -> yieldLocal(snapshot.data)
                        is RepoSnapshot.Remote -> yieldRemote(snapshot.data, snapshot.remote)
                    }
                }
            if (!failed) {
                runCompleted = true // before the handler, which may read it
                yieldCompletion()
            }
        }
        // A job cancelled before or during the run calls no terminal handler.
        job.invokeOnCompletion { runCompleted = true }
        return job
    }

    /**
     * The snapshots as a cold [Flow]. Each collection runs the [body] afresh, completes
     * when that run completes and throws its [RepoSyncError] when it fails.
     */
    public fun snapshots(): Flow<RepoSnapshot<T>> = flow {
        coroutineScope {
            val collection = this
            val events = Channel<Event<T>>(Channel.UNLIMITED)
            val receiver = ChannelReceiver(events, onlyLocalExpected)
            val producer = launch {
                try {
                    body(receiver)
                    receiver.giveUp()
                } catch (error: Throwable) {
                    rethrowIfFatal(error)
                    // The collection itself was cancelled: the collector ends with its own
                    // cancellation, so there is nothing to report, and nothing to rethrow
                    // that could replace that cancellation.
                    if (!collection.isActive) return@launch
                    // Anything else, a CancellationException included (a body that cancelled
                    // only its own coroutine, or its own timeout), is the body failing: left
                    // unreported, it would keep the collector waiting on an open channel.
                    receiver.fail(error as? RepoSyncError ?: RepoSyncError.FailedRetrieving(error))
                }
            }
            try {
                for (event in events) {
                    when (event) {
                        is Event.Snapshot -> emit(event.snapshot)
                        is Event.Failure -> throw event.error
                        Event.Complete -> break
                    }
                }
            } finally {
                // However the collection ends (completed, failed, cancelled or stopped
                // early), drop what is still buffered and refuse every later send, so a
                // receiver the body kept cannot fill a channel nobody reads.
                receiver.discard()
                // Waits for the body: see the class documentation on cancellation.
                producer.cancel()
            }
        }
    }

    internal sealed interface Event<out T> {
        class Snapshot<out T>(val snapshot: RepoSnapshot<T>) : Event<T>
        class Failure(val error: RepoSyncError) : Event<Nothing>
        object Complete : Event<Nothing>
    }

    internal class ChannelReceiver<T>(
        private val events: Channel<Event<T>>,
        private val onlyLocalExpected: Boolean,
    ) : SnapshotReceiver<T> {
        private var finished = false

        /**
         * Whether the channel holds nothing and will never hold anything again. Read by
         * tests only, after the collection has ended, where the delicate
         * `isClosedForReceive` cannot race a receive.
         */
        @OptIn(DelicateCoroutinesApi::class)
        internal val isDrained: Boolean get() = events.isClosedForReceive

        @Synchronized
        override fun sendLocal(data: T) {
            if (finished) return
            events.trySend(Event.Snapshot(RepoSnapshot.Local(data)))
            if (onlyLocalExpected) finish(Event.Complete)
        }

        @Synchronized
        override fun sendRemote(data: T, from: String?, hold: Boolean) {
            if (finished) return
            events.trySend(Event.Snapshot(RepoSnapshot.Remote(data, from)))
            if (!hold) finish(Event.Complete)
        }

        @Synchronized
        override fun giveUp() {
            if (!finished) finish(Event.Complete)
        }

        @Synchronized
        override fun fail(error: RepoSyncError) {
            if (!finished) finish(Event.Failure(error))
        }

        /** Ends the run for good: buffered events are dropped, every later call ignored. */
        @Synchronized
        fun discard() {
            finished = true
            events.cancel()
        }

        private fun finish(event: Event<T>) {
            finished = true
            events.trySend(event)
            events.close()
        }
    }

    private companion object {
        const val ALREADY_RAN =
            "RepositoryFlow.run was already called: it runs once; collect snapshots() to run the flow again."
    }
}
