package redux

import io.zheref.bankai.udf.redux.Store
import io.zheref.bankai.udf.redux.createSameThreadEnforcedStore
import io.zheref.bankai.udf.redux.createTypedSameThreadEnforcedStore
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SameThreadEnforcedStoreTests {

    private fun onAnotherThread(block: () -> Unit): Throwable? {
        var failure: Throwable? = null
        thread(name = "elsewhere") {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }.join()
        return failure
    }

    @Test
    fun testWorksOnTheThreadThatCreatedIt() {
        val store: Store<Counter> = createSameThreadEnforcedStore(counter, Counter())
        var notified = 0
        val unsubscribe = store.subscribe { notified++ }

        store.dispatch(Inc(2))
        store.replaceReducer(counter)
        unsubscribe()
        store.dispatch(Inc(1))

        assertEquals(Counter(count = 3, log = listOf("INIT", "REPLACE")), store.getState())
        assertEquals(2, notified)
    }

    @Test
    fun testRefusesEveryCallFromAnotherThread() {
        val store = createSameThreadEnforcedStore(counter, Counter())

        assertIs<IllegalStateException>(onAnotherThread { store.getState() })
        assertIs<IllegalStateException>(onAnotherThread { store.dispatch(Inc(1)) })
        assertIs<IllegalStateException>(onAnotherThread { store.subscribe {} })
        assertIs<IllegalStateException>(onAnotherThread { store.replaceReducer(counter) })
        assertEquals(0, store.getState().count)
    }

    @Test
    fun testTypedVariantEnforcesTheSameThread() {
        val store = createTypedSameThreadEnforcedStore<Counter, CounterAction>({ state, action ->
            when (action) {
                is Inc -> state.copy(count = state.count + action.by)
                Reset -> state.copy(count = 0)
            }
        }, Counter())

        store.dispatch(Inc(5))
        assertEquals(5, store.state.count)
        assertIs<IllegalStateException>(onAnotherThread { store.dispatch(Reset) })
        assertNull(onAnotherThread { store.toString() })
    }

}
