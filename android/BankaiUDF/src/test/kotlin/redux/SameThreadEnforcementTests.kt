package redux

import io.zheref.bankai.udf.redux.Dispatcher
import io.zheref.bankai.udf.redux.GetState
import io.zheref.bankai.udf.redux.Middleware
import io.zheref.bankai.udf.redux.Reducer
import io.zheref.bankai.udf.redux.Store
import io.zheref.bankai.udf.redux.Thunk
import io.zheref.bankai.udf.redux.applyMiddleware
import io.zheref.bankai.udf.redux.createSameThreadEnforcedStore
import io.zheref.bankai.udf.redux.createThunkMiddleware
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * What `createSameThreadEnforcedStore` must refuse, beyond the public calls: whatever it
 * hands to middleware and thunks, the unsubscribe functions it returns, and a thread that
 * merely shares the creating thread's name.
 */
class SameThreadEnforcementTests {

    private object Increment

    private val counter: Reducer<Int> = { state, action ->
        if (action == Increment) state + 1 else state
    }

    /** Runs [block] on a new thread named [name] and returns what it threw, if anything. */
    private fun onThread(name: String = "elsewhere", block: () -> Unit): Throwable? {
        var failure: Throwable? = null
        thread(name = name) {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }.join()
        return failure
    }

    @Test
    fun aThunkCannotUseItsDispatchOrGetStateFromAnotherThread() {
        val store = createSameThreadEnforcedStore(counter, 0, applyMiddleware(createThunkMiddleware()))
        var leakedDispatch: Dispatcher? = null
        var leakedGetState: GetState<Int>? = null
        val leak: Thunk<Int> = { dispatch, getState, _ ->
            leakedDispatch = dispatch
            leakedGetState = getState
            Unit
        }
        store.dispatch(leak)
        val dispatch = assertNotNull(leakedDispatch)
        val getState = assertNotNull(leakedGetState)

        // Both used to run unchecked: the thunk middleware was given the base store.
        assertIs<IllegalStateException>(onThread { getState() })
        assertIs<IllegalStateException>(onThread { dispatch(Increment) })
        // A thunk action never reaches the base store, so the check must come first.
        assertIs<IllegalStateException>(onThread { dispatch(leak) })
        assertEquals(0, store.getState())

        // On the creating thread they still work.
        dispatch(Increment)
        assertEquals(1, getState())
    }

    @Test
    fun aMiddlewareCannotUseItsStoreFromAnotherThread() {
        var captured: Store<Int>? = null
        val capture: Middleware<Int> = { store ->
            captured = store
            { next -> { action -> next(action) } }
        }
        val store = createSameThreadEnforcedStore(counter, 0, applyMiddleware(capture))
        val leaked = assertNotNull(captured)

        assertIs<IllegalStateException>(onThread { leaked.getState() })
        assertIs<IllegalStateException>(onThread { leaked.dispatch(Increment) })
        assertIs<IllegalStateException>(onThread { leaked.subscribe {} })
        assertIs<IllegalStateException>(onThread { leaked.replaceReducer(counter) })
        assertEquals(0, store.getState())

        store.dispatch(Increment)
        assertEquals(1, leaked.getState())
    }

    @Test
    fun anotherThreadWithTheSameNameIsRefused() {
        var created: Store<Int>? = null
        thread(name = "store-owner") { created = createSameThreadEnforcedStore(counter, 0) }.join()
        val store = assertNotNull(created)

        // A different thread that only shares the name used to pass the check.
        assertIs<IllegalStateException>(onThread(name = "store-owner") { store.getState() })
        assertIs<IllegalStateException>(onThread(name = "store-owner") { store.dispatch(Increment) })
    }

    @Test
    fun renamingTheCreatingThreadDoesNotLockItOut() {
        val failure = onThread(name = "before-rename") {
            val store = createSameThreadEnforcedStore(counter, 0)
            Thread.currentThread().name = "after-rename"

            store.dispatch(Increment) // used to throw: the name no longer matched
            check(store.getState() == 1) { "state was ${store.getState()}" }
        }
        assertNull(failure)
    }

    @Test
    fun unsubscribingFromAnotherThreadIsRefused() {
        val store = createSameThreadEnforcedStore(counter, 0)
        var calls = 0
        val unsubscribe = store.subscribe { calls++ }

        // Used to run unchecked and mutate the listener list from the other thread.
        assertIs<IllegalStateException>(onThread { unsubscribe() })

        store.dispatch(Increment)
        assertEquals(1, calls, "the refused unsubscribe must leave the listener registered")

        unsubscribe()
        store.dispatch(Increment)
        assertEquals(1, calls, "unsubscribing on the creating thread still works")
    }

    @Test
    fun unsubscribingAMiddlewareSubscriptionFromAnotherThreadIsRefused() {
        var captured: Store<Int>? = null
        val capture: Middleware<Int> = { store ->
            captured = store
            { next -> { action -> next(action) } }
        }
        val store = createSameThreadEnforcedStore(counter, 0, applyMiddleware(capture))
        var calls = 0
        val unsubscribe = assertNotNull(captured).subscribe { calls++ }

        assertIs<IllegalStateException>(onThread { unsubscribe() })
        store.dispatch(Increment)
        assertEquals(1, calls)
    }
}
