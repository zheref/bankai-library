package redux

import io.zheref.bankai.udf.redux.Reducer
import io.zheref.bankai.udf.redux.combineReducers
import io.zheref.bankai.udf.redux.compose
import io.zheref.bankai.udf.redux.plus
import io.zheref.bankai.udf.redux.typedReducer
import kotlin.test.Test
import kotlin.test.assertEquals

class CompositionTests {

    private val double: Reducer<Int> = { state, _ -> state * 2 }
    private val addOne: Reducer<Int> = { state, _ -> state + 1 }

    @Test
    fun testCombineReducersRunsThemInSequence() {
        assertEquals(7, combineReducers(double, addOne)(3, Unit))
        assertEquals(8, combineReducers(addOne, double)(3, Unit))
        assertEquals(3, combineReducers<Int>()(3, Unit))
    }

    @Test
    fun testPlusRunsTheLeftReducerFirst() {
        assertEquals(7, (double + addOne)(3, Unit))
        assertEquals(8, (addOne + double)(3, Unit))
    }

    @Test
    fun testCombinedReducersEachSeeTheAction() {
        val incs = typedReducer<Counter, Inc> { state, action -> state.copy(count = state.count + action.by) }
        val resets = typedReducer<Counter, Reset> { state, _ -> state.copy(count = 0) }
        val reducer = combineReducers(incs, resets)

        assertEquals(Counter(count = 2), reducer(Counter(), Inc(2)))
        assertEquals(Counter(count = 0), reducer(Counter(count = 5), Reset))
        assertEquals(Counter(count = 5), reducer(Counter(count = 5), "unknown"))
    }

    @Test
    fun testComposeAppliesRightToLeft() {
        val times2: (Int) -> Int = { it * 2 }
        val plus1: (Int) -> Int = { it + 1 }

        assertEquals(8, compose(times2, plus1)(3))
        assertEquals(7, compose(plus1, times2)(3))
        assertEquals(8, compose(listOf(times2, plus1))(3))
        assertEquals(3, compose<Int>()(3))
    }

}
