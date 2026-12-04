package redux

import io.zheref.bankai.udf.redux.Middleware
import io.zheref.bankai.udf.redux.Thunk
import io.zheref.bankai.udf.redux.applyMiddleware
import io.zheref.bankai.udf.redux.createStore
import io.zheref.bankai.udf.redux.createThunkMiddleware
import io.zheref.bankai.udf.redux.middleware
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MiddlewareTests {

    private fun tracing(name: String, trace: MutableList<String>): Middleware<Counter> =
        middleware { _, next, action ->
            trace += "$name>"
            val result = next(action)
            trace += "<$name"
            result
        }

    @Test
    fun testTheFirstMiddlewareIsTheOutermost() {
        val trace = mutableListOf<String>()
        val store = createStore(counter, Counter(), applyMiddleware(tracing("a", trace), tracing("b", trace)))

        store.dispatch(Inc(1))

        assertEquals(listOf("a>", "b>", "<b", "<a"), trace)
        assertEquals(1, store.state.count)
    }

    @Test
    fun testMiddlewareCanRewriteOrSwallowActions() {
        val rewriting = middleware<Counter> { _, next, action ->
            when (action) {
                is Inc -> next(Inc(action.by * 10))
                "drop" -> "dropped"
                else -> next(action)
            }
        }
        val store = createStore(counter, Counter(), applyMiddleware(rewriting))

        store.dispatch(Inc(2))
        assertEquals("dropped", store.dispatch("drop"))

        assertEquals(20, store.state.count)
    }

    @Test
    fun testMiddlewareSeesTheStateAndDispatchesThroughTheWholeChain() {
        val trace = mutableListOf<String>()
        val doubling = middleware<Counter> { store, next, action ->
            val result = next(action)
            if (action is Inc && store.getState().count < 4) store.dispatch(Inc(store.getState().count))
            result
        }
        val store = createStore(counter, Counter(), applyMiddleware(tracing("outer", trace), doubling))

        store.dispatch(Inc(1))

        assertEquals(4, store.state.count)
        assertEquals(3, trace.count { it == "outer>" })
    }

    @Test
    fun testRefusesDispatchWhileMiddlewareIsBeingConstructed() {
        val eager: Middleware<Counter> = { store ->
            store.dispatch(Inc(1));
            { next -> { action -> next(action) } }
        }

        assertFailsWith<IllegalStateException> { createStore(counter, Counter(), applyMiddleware(eager)) }
    }

    @Test
    fun testThunksReceiveDispatchStateAndTheExtraArgument() {
        val store = createStore(
            counter,
            Counter(),
            applyMiddleware(createThunkMiddleware("extra")),
        )
        var extra: Any? = null
        val thunk: Thunk<Counter> = { dispatch, getState, argument ->
            extra = argument
            dispatch(Inc(getState().count + 5))
            "done"
        }

        assertEquals("done", store.dispatch(thunk))
        assertEquals("extra", extra)
        assertEquals(5, store.state.count)
    }

    @Test
    fun testPlainActionsPassThroughTheThunkMiddleware() {
        val trace = mutableListOf<String>()
        val store = createStore(
            counter,
            Counter(),
            applyMiddleware(createThunkMiddleware(), tracing("after-thunk", trace)),
        )
        val action = Inc(3)

        assertEquals(action, store.dispatch(action))
        assertEquals(3, store.state.count)
        assertEquals(listOf("after-thunk>", "<after-thunk"), trace)
    }

    @Test
    fun testAThunkCanDispatchAnotherThunk() {
        val store = createStore(counter, Counter(), applyMiddleware(createThunkMiddleware()))
        val inner: Thunk<Counter> = { dispatch, _, _ -> dispatch(Inc(2)) }
        val outer: Thunk<Counter> = { dispatch, _, _ -> dispatch(inner) }

        store.dispatch(outer)

        assertEquals(2, store.state.count)
    }

    @Test
    fun testRefusesAFunctionThatIsNotAThunk() {
        val store = createStore(counter, Counter(), applyMiddleware(createThunkMiddleware()))
        val notAThunk: () -> Unit = {}

        assertFailsWith<IllegalArgumentException> { store.dispatch(notAThunk) }
    }

}
