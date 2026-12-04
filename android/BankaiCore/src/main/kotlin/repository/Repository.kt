package io.zheref.bankai.core.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Instant

/**
 * What a fetch can be narrowed by. Implement it with whatever else your sources
 * filter on.
 *
 * @property onlyLocally Whether the fetch skips the remotes.
 */
public interface Filter {
    public val onlyLocally: Boolean
}

/**
 * An identifiable value that knows when it was last updated.
 *
 * @property updatedAt When the value last changed, or `null` when unknown.
 */
public interface Traceable<out Id> {
    public val id: Id
    public val updatedAt: Instant?
}

/**
 * A source of data that may need preparing before use.
 */
public interface DataSource {
    /**
     * Prepares the source: opens a database, a file, a connection. Does nothing unless
     * overridden. It suspends, so the work can move off the caller's thread
     * (`withContext(Dispatchers.IO)`) without blocking it.
     */
    public suspend fun prepare() {}
}

/**
 * The source a [Repository] reads first and stores into: a database, a cache, a file.
 */
public interface LocalDataSource<V : Traceable<*>, in F : Filter> : DataSource {
    public suspend fun store(items: List<V>)
    public suspend fun retrieve(filter: F?): List<V>
}

/**
 * A source a [Repository] pulls from after the local one and pushes saves to.
 *
 * @property label Names this remote in the snapshots it produces.
 */
public interface RemoteDataSource<V : Traceable<*>, in F : Filter> : DataSource {
    public val label: String
    public suspend fun pull(filter: F?): List<V>
    public suspend fun push(items: List<V>)
}

/**
 * A local-first repository over one [local] source and any number of [remotes].
 *
 * A fetch reads the local source first, then pulls each remote in turn. Every remote
 * snapshot is merged into the running result, keeping the most recently updated
 * version of each item (see [Traceable.updatedAt]), and every snapshot is delivered
 * through a [RepositoryFlow].
 */
public class Repository<V : Traceable<*>, F : Filter>(
    public val local: LocalDataSource<V, F>,
    remotes: List<RemoteDataSource<V, F>> = emptyList(),
) : DataSource {

    private val remoteSources = CopyOnWriteArrayList(remotes)

    /** The remotes, in the order they are pulled. */
    public val remotes: List<RemoteDataSource<V, F>> get() = remoteSources.toList()

    /** Adds [remote] after the existing remotes. */
    public fun addRemote(remote: RemoteDataSource<V, F>): Repository<V, F> = apply { remoteSources += remote }

    /** Prepares the local source, then every remote in order, one after the other. */
    override suspend fun prepare() {
        local.prepare()
        for (remote in remoteSources) remote.prepare()
    }

    /**
     * Fetches the items matching [filter]: the local snapshot first, then one merged
     * snapshot per remote. The flow completes after the last remote, or right after the
     * local snapshot when there are no remotes or [Filter.onlyLocally] is set. It fails
     * with [RepoSyncError.FailedRetrieving] or [RepoSyncError.FailedPulling] at the first
     * failing source, and pulls no further remotes. A fatal JVM error from a source (a
     * [VirtualMachineError], a [ThreadDeath] or a [LinkageError]) is not wrapped: it
     * propagates out of the flow as it is.
     *
     * A cancelled collection stops fetching: the caller's activity is checked after the
     * local source and after each remote return, and before each remote is pulled, so once
     * the collector is cancelled no further remote is pulled and no further snapshot is
     * sent, even when a source ignored the cancellation and returned normally.
     *
     * Snapshots are copies: the list the local source returned is never modified.
     *
     * The returned flow is cold: every collection of [RepositoryFlow.snapshots] reads the
     * local source and pulls the remotes again, from the remotes held when [fetch] was
     * called.
     */
    public fun fetch(filter: F? = null): RepositoryFlow<List<V>> {
        val remotes = if (filter?.onlyLocally == true) emptyList() else remoteSources.toList()
        return RepositoryFlow(onlyLocalExpected = remotes.isEmpty()) { receiver ->
            val snapshot = try {
                local.retrieve(filter).toMutableList()
            } catch (error: Throwable) {
                rethrowIfFatal(error)
                rethrowIfCancelled(error)
                receiver.fail(RepoSyncError.FailedRetrieving(error))
                return@RepositoryFlow
            }
            // A source can return normally after the collector was cancelled; sending does
            // not suspend, so these checks are what stop the fetch there.
            currentCoroutineContext().ensureActive()
            receiver.sendLocal(snapshot.toList())

            remotes.forEachIndexed { index, remote ->
                currentCoroutineContext().ensureActive()
                val remoteSnapshot = try {
                    remote.pull(filter)
                } catch (error: Throwable) {
                    rethrowIfFatal(error)
                    rethrowIfCancelled(error)
                    receiver.fail(RepoSyncError.FailedPulling(error))
                    return@RepositoryFlow
                }
                currentCoroutineContext().ensureActive()
                resolveMostRecentData(snapshot, remoteSnapshot)
                receiver.sendRemote(snapshot.toList(), remote.label, hold = index != remotes.lastIndex)
            }
        }
    }

    /**
     * Stores [items] locally, then pushes them to every remote in order unless
     * [attemptPush] is `false`.
     *
     * Failures are thrown, as the Swift and TypeScript `save` throw: the caller catches
     * [RepoSyncError] (or wraps the call, e.g. in `runCatching`) where it wants a value or
     * a state. Anything a source throws while the save is active is wrapped, other
     * `Error`s and a source's own `withTimeout` included, except a fatal JVM error (a
     * [VirtualMachineError] such as [OutOfMemoryError] or [StackOverflowError], a
     * [ThreadDeath] or a [LinkageError]), which propagates as it is.
     *
     * **Cancellation** rolls nothing back. Each step is committed once its source
     * returns, and the caller's activity is checked before the local store, after it and
     * after each push, so when the calling coroutine is cancelled:
     * - before `save` is called, nothing is stored or pushed;
     * - during [LocalDataSource.store], the local source sees the cancellation, and
     *   whether it kept anything is up to it; nothing is pushed;
     * - during a remote's [RemoteDataSource.push], the local store and every remote
     *   before it are committed, that remote sees the cancellation and decides what it
     *   applied, and the remotes after it are never pushed.
     *
     * A source that ignores the cancellation and returns normally (an atomic write in
     * `NonCancellable`, say) has committed its step, and the save stops right after it.
     * Either way `save` ends with the calling coroutine's own [CancellationException],
     * even after the last step, never a normal return, never a [RepoSyncError] and never
     * what the source threw: a source that answers the
     * cancellation with another exception (an `IOException` from a closed socket, say)
     * has it attached to that cancellation as suppressed. Save again to bring the
     * remaining remotes up to date.
     *
     * @throws RepoSyncError.FailedStoring when the local source fails; nothing is pushed.
     * @throws RepoSyncError.FailedPushing at the first remote that fails; the local store
     * and the remotes before it stay committed, and the remotes after it are not pushed.
     */
    public suspend fun save(items: List<V>, attemptPush: Boolean = true) {
        // A source can return normally after the caller was cancelled (an atomic write in
        // NonCancellable, say): these checks stop the save there, and end it cancelled.
        currentCoroutineContext().ensureActive()
        try {
            local.store(items)
        } catch (error: Throwable) {
            rethrowIfFatal(error)
            rethrowIfCancelled(error)
            throw RepoSyncError.FailedStoring(error)
        }
        currentCoroutineContext().ensureActive()
        if (!attemptPush) return
        for (remote in remoteSources) {
            try {
                remote.push(items)
            } catch (error: Throwable) {
                rethrowIfFatal(error)
                rethrowIfCancelled(error)
                throw RepoSyncError.FailedPushing(error)
            }
            currentCoroutineContext().ensureActive()
        }
    }
}

/**
 * Ends with the calling coroutine's own [CancellationException] when that coroutine has
 * been cancelled, so cancellation is never reported as a source failure, whatever the
 * source threw on its way out: an [error] that is not itself a [CancellationException]
 * (a socket closed under a remote, say) is attached to it as suppressed. Otherwise
 * returns, and the caller wraps [error]: a
 * [kotlinx.coroutines.TimeoutCancellationException] from a source's own `withTimeout`
 * arrives while the caller is still active, and is the source failing.
 */
private suspend fun rethrowIfCancelled(error: Throwable) {
    val context = currentCoroutineContext()
    if (context.isActive) return
    try {
        context.ensureActive()
    } catch (cancellation: CancellationException) {
        if (error !is CancellationException) cancellation.addSuppressed(error)
        throw cancellation
    }
    throw error // not reached: an inactive coroutine's ensureActive always throws
}

/**
 * Lets [error] propagate unwrapped when it is a fatal JVM error: a [VirtualMachineError]
 * ([OutOfMemoryError], [StackOverflowError], …), a [ThreadDeath] or a [LinkageError]
 * ([NoClassDefFoundError], …). Those say the runtime itself is broken, not that a
 * source failed, so they are never turned into a recoverable [RepoSyncError]. Otherwise
 * returns.
 */
internal fun rethrowIfFatal(error: Throwable) {
    if (error is VirtualMachineError || error is ThreadDeath || error is LinkageError) throw error
}

/**
 * Merges [remote] into [snapshot] in place. A remote item replaces the local item with
 * its id unless both carry `updatedAt` and the local one is at least as recent. Remote
 * items with new ids are appended.
 */
internal fun <V : Traceable<*>> resolveMostRecentData(snapshot: MutableList<V>, remote: List<V>) {
    for (item in remote) {
        val index = snapshot.indexOfFirst { it.id == item.id }
        if (index < 0) {
            snapshot += item
            continue
        }
        val remoteDate = item.updatedAt
        val localDate = snapshot[index].updatedAt
        if (remoteDate == null || localDate == null || remoteDate > localDate) {
            snapshot[index] = item
        }
    }
}
