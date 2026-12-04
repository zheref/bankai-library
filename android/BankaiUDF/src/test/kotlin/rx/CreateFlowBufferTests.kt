package rx

import io.zheref.bankai.udf.rx.ZEvent
import io.zheref.bankai.udf.rx.createFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** `createFlow`'s overflow policy: an unlimited buffer, so a fast producer loses nothing. */
class CreateFlowBufferTests {

    // callbackFlow's default buffer holds 64; trySend failed silently past that.
    private val count = 1_000

    @Test
    fun aProducerFasterThanItsCollectorLosesNoValues() = runTest {
        val flow = createFlow<Int, Throwable> { send ->
            repeat(count) { send(ZEvent.Value(it)) }
            send(ZEvent.Complete)
            Job()
        }

        assertEquals((0 until count).toList(), flow.toList())
    }

    @Test
    fun aFailureArrivesAfterEveryValueSentBeforeIt() = runTest {
        val received = mutableListOf<Int>()
        var failure: Throwable? = null

        createFlow<Int, IllegalStateException> { send ->
            repeat(count) { send(ZEvent.Value(it)) }
            send(ZEvent.Failure(IllegalStateException("boom")))
            Job()
        }
            .catch { failure = it }
            .collect { received += it }

        assertEquals((0 until count).toList(), received)
        assertIs<IllegalStateException>(failure)
    }

    @Test
    fun aValueSentAfterTheFlowEndedIsDroppedWithoutThrowing() = runTest {
        val flow = createFlow<Int, Throwable> { send ->
            send(ZEvent.Value(1))
            send(ZEvent.Complete)
            send(ZEvent.Value(2)) // the flow has ended: dropped, and the producer is not thrown at
            Job()
        }

        assertEquals(listOf(1), flow.toList())
    }
}
