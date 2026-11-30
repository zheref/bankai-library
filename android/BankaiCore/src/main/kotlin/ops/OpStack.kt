package io.zheref.bankai.core.ops

/**
 * Why an operation failed, and whether the caller can recover from it.
 *
 * Compared by value ([message] and [recoverable]), like the Swift original.
 */
public data class OpError(
    override val message: String,
    val recoverable: Boolean = false,
) : Exception(message)

/**
 * Where an [Op] is in its lifecycle.
 */
public sealed interface OpStatus {
    public data object Pending : OpStatus
    public data object Ongoing : OpStatus
    public data object Completed : OpStatus
    public data class Failed(val error: OpError) : OpStatus
}

/**
 * One tracked operation.
 *
 * @property isProgressCountable Whether this operation counts towards the progress
 * an [OpStack] reports.
 */
public data class Op(
    val name: String,
    val status: OpStatus,
    val isProgressCountable: Boolean = true,
) {
    /** Whether the operation has completed or failed. */
    val isResolved: Boolean
        get() = status == OpStatus.Completed || status is OpStatus.Failed

    /** Whether the operation has failed. */
    val isFailed: Boolean
        get() = status is OpStatus.Failed

    /** The error the operation failed with, or `null` when it has not failed. */
    val error: OpError?
        get() = (status as? OpStatus.Failed)?.error

    public companion object {
        /** An operation that has already started: [OpStatus.Ongoing]. */
        public fun starting(name: String, isProgressCountable: Boolean = true): Op =
            Op(name, OpStatus.Ongoing, isProgressCountable)
    }
}

/**
 * An immutable stack of operations under one [key], e.g. everything a screen is
 * loading. Once every operation has resolved, the stack resets to empty.
 *
 * Every mutator returns a new stack and leaves this one unchanged, so a stack can live
 * in a Redux state or a `StateFlow` as-is.
 *
 * @property ops The operations currently held, oldest first.
 */
public data class OpStack(
    val key: String,
    val ops: List<Op> = emptyList(),
) {
    /** Progress-countable operations that have not resolved yet. */
    val scheduledOpsCount: Int
        get() = ops.count { it.isProgressCountable && !it.isResolved }

    /** Progress-countable operations that have resolved. */
    val resolvedOpsCount: Int
        get() = ops.count { it.isProgressCountable && it.isResolved }

    /** The messages of every failed operation, oldest first. */
    val failureMessages: List<String>
        get() = ops.mapNotNull { it.error?.message }

    /** This stack with [op] pushed on top. */
    public fun pushing(op: Op): OpStack = copy(ops = ops + op)

    /**
     * This stack with the first operation named [opName] completed. An unknown name
     * returns this stack unchanged.
     */
    public fun completed(opName: String): OpStack = resolving(opName, OpStatus.Completed)

    /**
     * This stack with the first operation named [opName] failed with [error]. An
     * unknown name returns this stack unchanged.
     */
    public fun failed(opName: String, error: OpError): OpStack =
        resolving(opName, OpStatus.Failed(error))

    private fun resolving(opName: String, status: OpStatus): OpStack {
        val index = ops.indexOfFirst { it.name == opName }
        if (index < 0) return this
        val resolved = ops.toMutableList().apply { this[index] = this[index].copy(status = status) }
        return copy(ops = if (resolved.all { it.isResolved }) emptyList() else resolved)
    }

    public companion object {
        /** An empty stack. */
        public fun idle(key: String): OpStack = OpStack(key)

        /** A stack holding [op]. */
        public fun loading(op: Op, key: String): OpStack = idle(key).pushing(op)
    }
}
