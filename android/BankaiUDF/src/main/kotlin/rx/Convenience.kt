package io.zheref.bankai.udf.rx

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

public sealed class ZEvent<out T, out E: Throwable> {
    public data object Complete: ZEvent<Nothing, Nothing>()
    public data class Failure<E: Throwable>(val error: E): ZEvent<Nothing, E>()
    public data class Value<T>(val value: T): ZEvent<T, Nothing>()
}

// Void to * values
public typealias ZSubjectOf<T> = MutableSharedFlow<T>
/** Emits [value] into this subject, suspending while its buffer is full (see [MutableSharedFlow.emit]). */
public suspend fun <T> ZSubjectOf<T>.send(value: T): Unit = emit(value)
public typealias ZFlowOf<T> = Flow<T>

/**
 * Turns a callback-style producer into a cold [Flow]. [collector] starts producing into the
 * function it is given and returns the [Job] to cancel when the flow ends: on
 * [ZEvent.Complete], on [ZEvent.Failure] (thrown to the collector after every value sent
 * before it), or when the collector stops collecting.
 *
 * **Overflow policy: an unlimited buffer.** The send function cannot suspend, so values
 * wait in a buffer until the collector takes them, and memory grows while the collector
 * lags; no value is lost and none is reordered. (The TypeScript port's `createFlow` does
 * the same by default.) A consumer that wants a bound can apply `conflate()` or
 * `buffer(capacity, onBufferOverflow)` with a drop policy to the returned flow.
 *
 * A send can therefore fail only once the flow has ended: the producer already sent
 * `Complete` or `Failure`, or the collector stopped. Such an event has no one to go to: it
 * is dropped, and the producer is not thrown at.
 */
public fun <T, E: Throwable> createFlow(collector: suspend ((ZEvent<T, E>) -> Unit) -> Job): ZFlowOf<T> = callbackFlow {
    val job = collector { event ->
        when (event) {
            is ZEvent.Value -> {
                val result = trySend(event.value)
                // With an unlimited buffer, a failed send means the channel is closed: the
                // flow has ended, so the value is dropped on purpose (see the KDoc).
                check(result.isSuccess || result.isClosed) {
                    "createFlow's buffer is unlimited; a send can only fail once the flow has ended"
                }
            }
            is ZEvent.Complete -> close()
            is ZEvent.Failure -> close(event.error)
        }
    }

    awaitClose { job.cancel() }
}.buffer(Channel.UNLIMITED)
