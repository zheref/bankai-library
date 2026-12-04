package io.zheref.bankai.udf.redux

/**
 * Creates a Redux store that can only be accessed from the same thread.
 * Any call to the store's functions called from a thread other than thread
 * from which it was created will throw an IllegalStateException. "The thread" is
 * the creating `Thread` object itself, not its name: another thread with the same
 * name is refused, and renaming the creating thread does not lock it out.
 *
 * Most use cases will want to use [createThreadSafeStore] or [createStore]
 * More details:   TODO add documentation link
 *
 * see [createStore] for details on store params/behavior
 */
public fun <State> createSameThreadEnforcedStore(
    reducer: Reducer<State>,
    preloadedState: State,
    enhancer: StoreEnhancer<State>? = null
): Store<State> {
    // The creating thread itself, compared by identity: a name is mutable and need not be
    // unique, so it is kept for the error message only.
    val storeThread = Thread.currentThread()
    val storeThreadName = storeThread.name
    fun checkSameThread() {
        val current = Thread.currentThread()
        check(current === storeThread) {
            """
          |You may not call the store from a thread other than the thread on which it was created.
          |This includes: getState(), dispatch(), subscribe(), and replaceReducer()
          |This store was created on: '$storeThreadName' and current
          |thread is '${current.name}'
            """.trimMargin()
        }
    }

    // The enhancer builds on a store that is already checked, so the store it hands to
    // middleware (and, through the thunk middleware, the dispatch and getState a thunk
    // receives) refuses another thread too. The outer wrapper keeps every public call
    // checked before any middleware runs, whatever store the enhancer returns.
    val enhanced = if (enhancer == null) {
        createStore(reducer, preloadedState)
    } else {
        enhancer { r, initialState, _ ->
            createStore(r, initialState).checkedBy(::checkSameThread)
        }(reducer, preloadedState, null)
    }
    return enhanced.checkedBy(::checkSameThread)
}

/**
 * Wraps this store so that each of its functions, and each unsubscribe function that
 * `subscribe` returns, calls [checkSameThread] first. A
 * dispatcher assigned to the wrapper's `dispatch` (as `applyMiddleware` does) is wrapped
 * the same way, so the composed middleware chain is checked before it runs.
 */
private fun <State> Store<State>.checkedBy(checkSameThread: () -> Unit): Store<State> {
    val base = this
    return object : Store<State> {
        override val store: Store<State> = this

        override val getState: GetState<State> = {
            checkSameThread()
            base.getState()
        }

        override var dispatch: Dispatcher = { action ->
            checkSameThread()
            base.dispatch(action)
        }
            set(value) {
                field = { action ->
                    checkSameThread()
                    value(action)
                }
            }

        override val subscribe: (StoreSubscriber) -> StoreSubscription = { storeSubscriber ->
            checkSameThread()
            val unsubscribe = base.subscribe(storeSubscriber)
            // Unsubscribing mutates the same listener lists, so it is checked as well.
            val checkedUnsubscribe: StoreSubscription = {
                checkSameThread()
                unsubscribe()
            }
            checkedUnsubscribe
        }

        override val replaceReducer: (Reducer<State>) -> Unit = { reducer ->
            checkSameThread()
            base.replaceReducer(reducer)
        }
    }
}

/**
 * Creates a [TypedStore]. For further details see the matching [createSameThreadEnforcedStore].
 */
public inline fun <State, reified Action : Any> createTypedSameThreadEnforcedStore(
    crossinline reducer: TypedReducer<State, Action>,
    preloadedState: State,
    noinline enhancer: StoreEnhancer<State>? = null
): TypedStore<State, Action> = createSameThreadEnforcedStore(
    reducer = typedReducer(reducer),
    preloadedState,
    enhancer,
).asTyped()