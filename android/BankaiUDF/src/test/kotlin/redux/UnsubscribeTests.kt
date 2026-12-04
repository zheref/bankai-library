package redux

import io.zheref.bankai.udf.redux.Reducer
import io.zheref.bankai.udf.redux.Store
import io.zheref.bankai.udf.redux.createSameThreadEnforcedStore
import io.zheref.bankai.udf.redux.createStore
import io.zheref.bankai.udf.redux.createTypedSameThreadEnforcedStore
import io.zheref.bankai.udf.redux.createTypedStore
import kotlin.test.Test
import kotlin.test.assertEquals

class UnsubscribeTests {

    private object Increment

    private val counter: Reducer<Int> = { state, action ->
        if (action == Increment) state + 1 else state
    }

    private val stores: Map<String, () -> Store<Int>> = mapOf(
        "createStore" to { createStore(counter, 0) },
        "createSameThreadEnforcedStore" to { createSameThreadEnforcedStore(counter, 0) },
        "createTypedStore" to {
            createTypedStore<Int, Increment>({ state, _ -> state + 1 }, 0).store
        },
        "createTypedSameThreadEnforcedStore" to {
            createTypedSameThreadEnforcedStore<Int, Increment>({ state, _ -> state + 1 }, 0).store
        },
    )

    @Test
    fun unsubscribingTwiceIsANoOp() {
        stores.forEach { (name, make) ->
            val store = make()
            var calls = 0
            val unsubscribe = store.subscribe { calls++ }

            store.dispatch(Increment)
            unsubscribe()
            unsubscribe() // threw IndexOutOfBoundsException (removeAt(-1)) before the fix

            store.dispatch(Increment)
            assertEquals(1, calls, "$name: listener ran after unsubscribe")
            assertEquals(2, store.getState(), "$name: state")
        }
    }

    @Test
    fun unsubscribingTwiceDoesNotRemoveAnotherSubscription() {
        stores.forEach { (name, make) ->
            val store = make()
            var calls = 0
            val listener = { calls++; Unit }
            val first = store.subscribe(listener)
            store.subscribe(listener) // the same listener, registered a second time

            first()
            first() // removed the second registration before the fix

            store.dispatch(Increment)
            assertEquals(1, calls, "$name: the second subscription must still be live")
        }
    }
}
