package io.zheref.bankai.core.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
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
 * The sending side of a [RepositoryFlow], handed to the flow's body. Every call after
 * the flow has completed or failed is ignored. Safe to call from any thread.
 */
public interface SnapshotReceiver<in T> {
    /** Sends a local snapshot. Completes the flow when only a local snapshot is expected. */
    public fun sendLocal(data: T)

    /** Sends a remote snapshot [from] the named remote. Completes the flow unless [hold]. */
    public fun sendRemote(data: T, from: String? = null, hold: Boolean = false)

    /** Completes the flow without another snapshot. */
    public fun giveUp()

    /** Fails the flow with [error]. */
    public fun fail(error: RepoSyncError)
}

/**
 * A one-shot flow of snapshots over time: a local snapshot, then zero or more remote
 * snapshots, then completion or failure. Nothing runs until it is consumed, in one of
 * two ways:
 *
 * - [run] in a [CoroutineScope], delivering to the [onLocal], [onRemote], [onFailure]
 *   and [onCompletion] handlers (register them before calling [run]), or
 * - [snapshots], a cold [Flow] that completes when the repository flow completes and
 *   throws the [RepoSyncError] when it fails.
 *
 * A flow has exactly one consumer and runs at most once: a second [run] or [snapshots],
 * or a second collection of the same [snapshots], throws [IllegalStateException]. Fetch
 * again for a fresh flow.
 *
 * The [body] runs in the consumer's coroutine scope. It is cancelled when the consumer
 * stops (or its [Job] is cancelled) and once the flow has completed or failed. A body
 * that returns without completing the flow completes it, and an exception escaping the
 * body fails it with [RepoSyncError.FailedRetrieving] (or with the [RepoSyncError] it
 * threw).
 *
 * @property onlyLocalExpected Whether the flow completes right after its local snapshot.
 */
public class RepositoryFlow<T>(
    public val onlyLocalExpected: Boolean = false,
    private val body: suspend (SnapshotReceiver<T>) -> Unit,
) {
    private val claimed = AtomicBoolean(false)

    @Volatile
    private var completed = false

    @Volatile
    private var yieldLocal: (T) -> Unit = {}

    @Volatile
    private var yieldRemote: (T, String?) -> Unit = { _, _ -> }

    @Volatile
    private var yieldFailure: (RepoSyncError) -> Unit = {}

    @Volatile
    private var yieldCompletion: () -> Unit = {}

    /** Whether the flow has completed, failed or been cancelled. */
    public val hasCompleted: Boolean get() = completed

    /** Handles the local snapshot when consumed with [run]. */
    public fun onLocal(handler: (T) -> Unit): RepositoryFlow<T> = apply { yieldLocal = handler }

    /** Handles each remote snapshot, with the remote's label, when consumed with [run]. */
    public fun onRemote(handler: (T, String?) -> Unit): RepositoryFlow<T> = apply { yieldRemote = handler }

    /** Handles the failure when consumed with [run]. */
    public fun onFailure(handler: (RepoSyncError) -> Unit): RepositoryFlow<T> = apply { yieldFailure = handler }

    /** Handles the completion when consumed with [run]. */
    public fun onCompletion(handler: () -> Unit): RepositoryFlow<T> = apply { yieldCompletion = handler }

    /**
     * Starts the flow in [scope], delivering to the `on…` handlers. Cancel the returned
     * [Job] to stop it: no handler is called after that.
     *
     * An exception thrown by a handler is never reported to [onFailure]; it fails the
     * job and reaches [scope]'s exception handling like any other uncaught exception.
     */
    public fun run(scope: CoroutineScope): Job {
        val snapshots = snapshots()
        return scope.launch {
            var failed = false
            snapshots
                .catch { error ->
                    if (error !is RepoSyncError) throw error
                    failed = true
                    yieldFailure(error)
                }
                .collect { snapshot ->
                    when (snapshot) {
                        is RepoSnapshot.Local -> yieldLocal(snapshot.data)
                        is RepoSnapshot.Remote -> yieldRemote(snapshot.data, snapshot.remote)
                    }
                }
            if (!failed) yieldCompletion()
        }
    }

    /**
     * Claims the flow and returns its snapshots as a cold [Flow], collectable once. The
     * returned flow completes when this one completes and throws its [RepoSyncError]
     * when it fails.
     */
    public fun snapshots(): Flow<RepoSnapshot<T>> {
        check(claimed.compareAndSet(false, true)) { ALREADY_RAN }
        val collected = AtomicBoolean(false)
        return flow {
            check(collected.compareAndSet(false, true)) { ALREADY_RAN }
            try {
                coroutineScope {
                    val events = Channel<Event<T>>(Channel.UNLIMITED)
                    val receiver = ChannelReceiver(events, onlyLocalExpected)
                    val producer = launch {
                        try {
                            body(receiver)
                            receiver.giveUp()
                        } catch (error: Throwable) {
                            // Our own cancellation: the consumer has gone, nothing to report.
                            if (error is CancellationException) ensureActive()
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
                        producer.cancel()
                    }
                }
            } finally {
                completed = true
            }
        }
    }

    private sealed interface Event<out T> {
        class Snapshot<out T>(val snapshot: RepoSnapshot<T>) : Event<T>
        class Failure(val error: RepoSyncError) : Event<Nothing>
        object Complete : Event<Nothing>
    }

    private class ChannelReceiver<T>(
        private val events: SendChannel<Event<T>>,
        private val onlyLocalExpected: Boolean,
    ) : SnapshotReceiver<T> {
        private var finished = false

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

        private fun finish(event: Event<T>) {
            finished = true
            events.trySend(event)
            events.close()
        }
    }

    private companion object {
        const val ALREADY_RAN =
            "RepositoryFlow already ran: a flow has one consumer; fetch again for a new flow."
    }
}
