package redux

import io.zheref.bankai.udf.redux.ActionTypes
import io.zheref.bankai.udf.redux.Reducer

internal data class Counter(val count: Int = 0, val log: List<String> = emptyList())

internal sealed interface CounterAction
internal data class Inc(val by: Int) : CounterAction
internal data object Reset : CounterAction

internal val counter: Reducer<Counter> = { state, action ->
    when (action) {
        is Inc -> state.copy(count = state.count + action.by)
        Reset -> state.copy(count = 0)
        ActionTypes.INIT -> state.copy(log = state.log + "INIT")
        ActionTypes.REPLACE -> state.copy(log = state.log + "REPLACE")
        else -> state
    }
}
