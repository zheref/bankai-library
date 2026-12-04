package ops

import io.zheref.bankai.core.ops.Op
import io.zheref.bankai.core.ops.OpError
import io.zheref.bankai.core.ops.OpException
import io.zheref.bankai.core.ops.OpStack
import io.zheref.bankai.core.ops.OpStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OpStackTests {

    @Test
    fun testStartingOpIsOngoingAndCountable() {
        val op = Op.starting("load")

        assertEquals(OpStatus.Ongoing, op.status)
        assertTrue(op.isProgressCountable)
        assertFalse(op.isResolved)
        assertFalse(op.isFailed)
        assertNull(op.error)
    }

    @Test
    fun testOpResolution() {
        val error = OpError("offline", recoverable = true)

        assertFalse(Op("a", OpStatus.Pending).isResolved)
        assertTrue(Op("a", OpStatus.Completed).isResolved)
        assertTrue(Op("a", OpStatus.Failed(error)).isResolved)
        assertTrue(Op("a", OpStatus.Failed(error)).isFailed)
        assertEquals(error, Op("a", OpStatus.Failed(error)).error)
    }

    @Test
    fun testOpErrorIsAPlainValueComparedByValue() {
        val error: Any = OpError("offline")

        assertFalse(error is Throwable) // no stack trace held in state
        assertEquals("offline", OpError("offline").message)
        assertEquals(OpError("offline"), error)
        assertFalse(OpError("offline").recoverable)
        assertTrue(OpError("offline") != OpError("offline", recoverable = true))
    }

    @Test
    fun testOpErrorConvertsToAndFromThrowables() {
        val error = OpError("offline", recoverable = true)
        val exception = error.toException()

        assertIs<OpException>(exception)
        assertEquals("offline", exception.message)
        assertEquals(error, exception.error)
        assertFailsWith<OpException> { throw error.toException() }

        assertEquals(OpError("disk full"), OpError.from(IllegalStateException("disk full")))
        assertEquals(OpError("disk full", recoverable = true), OpError.from(IllegalStateException("disk full"), recoverable = true))
        assertEquals(OpError("java.lang.IllegalStateException"), OpError.from(IllegalStateException()))
        assertEquals(error, OpError.from(exception, recoverable = true))
    }

    @Test
    fun testFactories() {
        assertEquals(OpStack("home"), OpStack.idle("home"))
        assertEquals(emptyList(), OpStack.idle("home").ops)

        val loading = OpStack.loading(Op.starting("load"), "home")
        assertEquals("home", loading.key)
        assertEquals(listOf(Op.starting("load")), loading.ops)
    }

    @Test
    fun testCountsProgressCollectsFailuresAndResetsOnceEverythingResolves() {
        var stack = OpStack.loading(Op.starting("load"), "home")
            .pushing(Op.starting("sync"))
            .pushing(Op.starting("telemetry", isProgressCountable = false))
        assertEquals(2, stack.scheduledOpsCount)
        assertEquals(0, stack.resolvedOpsCount)

        stack = stack.failed("sync", OpError("offline", recoverable = true))
        assertEquals(1, stack.scheduledOpsCount)
        assertEquals(1, stack.resolvedOpsCount)
        assertEquals(listOf("offline"), stack.failureMessages)

        stack = stack.completed("load")
        assertEquals(3, stack.ops.size)
        assertEquals(2, stack.resolvedOpsCount)

        stack = stack.completed("telemetry")
        assertEquals(emptyList(), stack.ops)
        assertEquals(emptyList(), stack.failureMessages)
    }

    @Test
    fun testUnknownNameLeavesTheStackUnchanged() {
        val stack = OpStack.loading(Op.starting("load"), "home")

        assertSame(stack, stack.completed("missing"))
        assertSame(stack, stack.failed("missing", OpError("x")))
    }

    @Test
    fun testMutatorsReturnNewStacksAndLeaveTheOriginalUntouched() {
        val original = OpStack.loading(Op.starting("load"), "home")
        val pushed = original.pushing(Op.starting("sync"))
        val completed = pushed.completed("load")

        assertEquals(1, original.ops.size)
        assertEquals(OpStatus.Ongoing, pushed.ops.first().status)
        assertEquals(OpStatus.Completed, completed.ops.first().status)
    }

    @Test
    fun testOnlyTheFirstOpWithANameIsResolved() {
        val stack = OpStack.idle("home")
            .pushing(Op.starting("load"))
            .pushing(Op.starting("load"))
            .completed("load")

        assertEquals(listOf(OpStatus.Completed, OpStatus.Ongoing), stack.ops.map { it.status })
    }

    // Parity with js/src/opStack.ts: the first op with the name is resolved again even
    // when it has already resolved, so a second op sharing the name never resolves by name.
    @Test
    fun testResolvingTheSameNameAgainReResolvesTheFirstOp() {
        val error = OpError("offline")
        val once = OpStack.idle("home")
            .pushing(Op.starting("load"))
            .pushing(Op.starting("load"))
            .completed("load")

        val twice = once.completed("load")
        assertEquals(listOf(OpStatus.Completed, OpStatus.Ongoing), twice.ops.map { it.status })

        val failed = twice.failed("load", error)
        assertEquals(listOf(OpStatus.Failed(error), OpStatus.Ongoing), failed.ops.map { it.status })
    }

}
