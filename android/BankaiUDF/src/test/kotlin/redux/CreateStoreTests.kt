package redux

import io.zheref.bankai.udf.redux.Reducer
import io.zheref.bankai.udf.redux.Store
import io.zheref.bankai.udf.redux.StoreEnhancer
import io.zheref.bankai.udf.redux.createStore
import io.zheref.bankai.udf.redux.createTypedStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class CreateStoreTests {

    @Test
    fun testDispatchesInitOnCreation() {
        val store = createStore(counter, Counter())

        assertEquals(Counter(log = listOf("INIT")), store.getState())
        assertEquals(store.getState(), store.state)
    }

    @Test
    fun testReducesActionsAndReturnsTheDispatchedAction() {
        val store = createStore(counter, Counter())
        val action = Inc(2)

        assertSame(action, store.dispatch(action))
        store.dispatch(Inc(3))
        assertEquals(5, store.state.count)
        store.dispatch(Reset)
        assertEquals(0, store.state.count)
    }

    @Test
    fun testNotifiesSubscribersAfterTheStateChanged() {
        val store = createStore(counter, Counter())
        val seen = mutableListOf<Int>()
        store.subscribe { seen += store.getState().count }

        store.dispatch(Inc(1))
        store.dispatch(Inc(2))

        assertEquals(listOf(1, 3), seen)
    }

    @Test
    fun testStopsNotifyingAfterUnsubscribing() {
        val store = createStore(counter, Counter())
        var calls = 0
        val unsubscribe = store.subscribe { calls++ }

        store.dispatch(Inc(1))
        unsubscribe()
        store.dispatch(Inc(1))

        assertEquals(1, calls)
    }

    @Test
    fun testSubscribingDuringANotificationTakesEffectOnTheNextDispatch() {
        val store = createStore(counter, Counter())
        var lateCalls = 0
        var subscribed = false
        store.subscribe {
            if (!subscribed) {
                subscribed = true
                store.subscribe { lateCalls++ }
            }
        }

        store.dispatch(Inc(1))
        assertEquals(0, lateCalls)
        store.dispatch(Inc(1))
        assertEquals(1, lateCalls)
    }

    @Test
    fun testUnsubscribingDuringANotificationDoesNotSkipTheCurrentOne() {
        val store = createStore(counter, Counter())
        var secondCalls = 0
        lateinit var unsubscribeSecond: () -> Unit
        var unsubscribed = false
        store.subscribe {
            if (!unsubscribed) {
                unsubscribed = true
                unsubscribeSecond()
            }
        }
        unsubscribeSecond = store.subscribe { secondCalls++ }

        store.dispatch(Inc(1))
        assertEquals(1, secondCalls)
        store.dispatch(Inc(1))
        assertEquals(1, secondCalls)
    }

    @Test
    fun testRefusesGetStateAndSubscribeFromInsideAReducer() {
        lateinit var store: Store<Int>
        store = createStore({ state, action ->
            when (action) {
                "peek" -> store.getState()
                "subscribe" -> store.subscribe {}
            }
            state
        }, 0)

        assertFailsWith<IllegalStateException> { store.dispatch("peek") }
        assertFailsWith<IllegalStateException> { store.dispatch("subscribe") }
        // The store recovers: isDispatching is reset even when the reducer throws.
        assertEquals(0, store.getState())
    }

    @Test
    fun testRefusesFunctionsAsActions() {
        val store = createStore(counter, Counter())

        assertFailsWith<IllegalArgumentException> { store.dispatch { } }
    }

    // Pins a KNOWN GAP inherited from the seed, not a behaviour to rely on: the "may not
    // dispatch while reducing" guard is commented out in CreateStore.kt, so a nested
    // dispatch from a reducer does not throw and its state is overwritten by the outer
    // reducer's result. Listed under "Inherited and left as-is" in PROVENANCE.md; when
    // the guard is restored, this test should expect the dispatch to throw instead.
    @Test
    fun testANestedDispatchFromAReducerIsOverwrittenByTheOuterResult() {
        lateinit var store: Store<Int>
        store = createStore({ state, action ->
            when (action) {
                "outer" -> {
                    store.dispatch("inner")
                    state + 1
                }
                "inner" -> state + 100
                else -> state
            }
        }, 0)

        store.dispatch("outer")

        assertEquals(1, store.getState())
    }

    @Test
    fun testReplaceReducerDispatchesReplaceAndUsesTheNewReducer() {
        val store = createStore(counter, Counter())
        val doubling: Reducer<Counter> = { state, action ->
            if (action is Inc) state.copy(count = state.count + 2 * action.by) else counter(state, action)
        }

        store.replaceReducer(doubling)
        store.dispatch(Inc(1))

        assertEquals(Counter(count = 2, log = listOf("INIT", "REPLACE")), store.state)
    }

    @Test
    fun testAnEnhancerWrapsTheStoreCreator() {
        val created = mutableListOf<Counter>()
        val recording: StoreEnhancer<Counter> = { creator ->
            { reducer, initialState, enhancer ->
                created += initialState
                creator(reducer, initialState, enhancer)
            }
        }

        val store = createStore(counter, Counter(count = 7), recording)
        store.dispatch(Inc(1))

        assertEquals(listOf(Counter(count = 7)), created)
        assertEquals(8, store.state.count)
    }

    @Test
    fun testTypedStoreReducesOnlyItsActionType() {
        val store = createTypedStore<Counter, CounterAction>({ state, action ->
            when (action) {
                is Inc -> state.copy(count = state.count + action.by)
                Reset -> state.copy(count = 0)
            }
        }, Counter())

        store.dispatch(Inc(4))
        assertEquals(4, store.state.count)
        // INIT is not a CounterAction, so the typed reducer never saw it.
        assertEquals(emptyList(), store.state.log)

        store.replaceReducer { state, _ -> state.copy(count = -1) }
        assertEquals(4, store.state.count)
        store.dispatch(Reset)
        assertEquals(-1, store.state.count)
        assertEquals(-1, store.store.getState().count)
    }

}
