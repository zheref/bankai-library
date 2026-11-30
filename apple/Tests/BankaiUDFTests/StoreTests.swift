//
//  StoreTests.swift
//  BankaiUDFTests
//
//  Ported from js/test/udf.test.ts, the behavioural spec of the TypeScript port.
//

import Testing
import BankaiUDF

private struct Counter: Equatable {
    var count = 0
    var log: [String] = []
}

private enum CounterAction {
    case inc(by: Int)
    case reset
}

/// Handles the counter's own actions and logs the store's built-in ones.
private func counter(_ state: Counter, _ action: Any) -> Counter {
    var state = state
    switch action {
    case let builtIn as ActionTypes:
        state.log.append(builtIn.rawValue)
    case CounterAction.inc(let by) as CounterAction:
        state.count += by
    case CounterAction.reset as CounterAction:
        state.count = 0
    default:
        break
    }
    return state
}

private struct Empty {}

// MARK: - createStore

@Suite("createStore")
struct CreateStoreTests {

    @Test("dispatches INIT on creation and reduces actions")
    func initAndReduce() throws {
        let store = try createStore(counter, Counter())
        #expect(try store.state.log == ["@@bankai/INIT"])
        try store.dispatch(CounterAction.inc(by: 2))
        #expect(try store.getState().count == 2)
    }

    @Test("notifies subscribers and stops after unsubscribing (twice is a no-op)")
    func subscribeAndUnsubscribe() throws {
        let store = try createStore(counter, Counter())
        var calls = 0
        let unsubscribe = try store.subscribe { calls += 1 }
        try store.dispatch(CounterAction.inc(by: 1))
        try unsubscribe()
        try unsubscribe()
        try store.dispatch(CounterAction.inc(by: 1))
        #expect(calls == 1)
    }

    @Test("refuses getState from inside a reducer and thunks as actions")
    func refusesGetStateAndThunks() throws {
        var store: Store<Int>?
        store = try createStore({ state, action in
            if action as? String == "peek" { _ = try store?.getState() }
            return state
        }, 0)
        #expect(throws: StoreError.getStateWhileReducing) { try store?.dispatch("peek") }
        let thunk = Thunk<Int> { _, _, _ in "never run" }
        #expect(throws: StoreError.nonPlainAction) { try store?.dispatch(thunk) }
    }

    @Test("refuses a dispatch from inside a reducer instead of losing state")
    func refusesDispatchFromReducer() throws {
        var store: Store<Int>?
        store = try createStore({ state, action in
            if action as? String == "outer" { try store?.dispatch("inner") }
            return action as? String == "inner" ? state + 100 : state + 1
        }, 0)
        let before = try #require(try store?.state)
        #expect(throws: StoreError.dispatchWhileReducing) { try store?.dispatch("outer") }
        #expect(try store?.state == before)
    }

    @Test("refuses subscribe and unsubscribe from inside a reducer")
    func refusesSubscriptionChangesFromReducer() throws {
        var store: Store<Int>?
        var unsubscribe: StoreSubscription?
        store = try createStore({ state, action in
            switch action as? String {
            case "subscribe": _ = try store?.subscribe {}
            case "unsubscribe": try unsubscribe?()
            default: break
            }
            return state
        }, 0)
        unsubscribe = try store?.subscribe {}
        #expect(throws: StoreError.subscribeWhileReducing) { try store?.dispatch("subscribe") }
        #expect(throws: StoreError.unsubscribeWhileReducing) { try store?.dispatch("unsubscribe") }
    }

    @Test("snapshots listeners: a listener added during a dispatch runs from the next one")
    func snapshotsListeners() throws {
        let store = try createStore(counter, Counter())
        var late = 0
        var subscribedLate = false
        _ = try store.subscribe {
            if !subscribedLate {
                subscribedLate = true
                _ = try? store.subscribe { late += 1 }
            }
        }
        try store.dispatch(CounterAction.inc(by: 1))
        #expect(late == 0)
        try store.dispatch(CounterAction.inc(by: 1))
        #expect(late == 1)
    }

    @Test("dispatches REPLACE when the reducer is replaced")
    func replaceReducer() throws {
        let store = try createStore(counter, Counter())
        try store.replaceReducer(counter)
        #expect(try store.state.log == ["@@bankai/INIT", "@@bankai/REPLACE"])
    }

    @Test("refuses replaceReducer from inside a reducer and keeps the old reducer")
    func refusesReplaceReducerFromReducer() throws {
        var store: Store<Int>?
        store = try createStore({ state, action in
            if action as? String == "swap" { try store?.replaceReducer { _, _ in -1 } }
            return state + 1
        }, 0)
        #expect(throws: StoreError.dispatchWhileReducing) { try store?.dispatch("swap") }
        try store?.dispatch("tick")
        #expect(try store?.state == 2)
    }

    @Test("dispatch returns the action it was given")
    func dispatchReturnsAction() throws {
        let store = try createStore(counter, Counter())
        #expect(try store.dispatch("anything") as? String == "anything")
    }
}

// MARK: - combineReducers / compose / typedReducer

@Suite("combineReducers / compose")
struct CombineAndComposeTests {

    @Test("runs reducers in sequence (BankaiUDF semantics)")
    func combinesInSequence() throws {
        let double: Reducer<Int> = { state, _ in state * 2 }
        let addOne: Reducer<Int> = { state, _ in state + 1 }
        #expect(try combineReducers(double, addOne)(3, Empty()) == 7)
    }

    @Test("composes right to left")
    func composesRightToLeft() {
        #expect(compose({ (x: Int) in x * 2 }, { (x: Int) in x + 1 })(3) == 8)
        #expect(compose([(Int) -> Int]())(3) == 3)
    }

    @Test("typedReducer handles its own action type and passes the rest through")
    func typedReducerFilters() throws {
        let reducer: Reducer<Int> = typedReducer { (state: Int, action: CounterAction) in
            if case .inc(let by) = action { return state + by }
            return 0
        }
        #expect(try reducer(1, CounterAction.inc(by: 2)) == 3)
        #expect(try reducer(1, "something else") == 1)
    }
}

// MARK: - applyMiddleware and thunks

@Suite("applyMiddleware and thunks")
struct MiddlewareTests {

    @Test("runs middleware in order and lets thunks dispatch")
    func middlewareAndThunks() throws {
        var seen: [String] = []
        let logger = middleware { (_: Store<Counter>, next, action) in
            if case .inc? = action as? CounterAction { seen.append("inc") }
            return try next(action)
        }
        let store = try createStore(
            counter,
            Counter(),
            applyMiddleware(createThunkMiddleware(extraArgument: "extra"), logger)
        )
        var extra: Any?
        let thunk = Thunk<Counter> { dispatch, getState, argument in
            extra = argument
            _ = try dispatch(CounterAction.inc(by: try getState().count + 5))
            return "done"
        }
        #expect(try store.dispatch(thunk) as? String == "done")
        #expect(extra as? String == "extra")
        #expect(try store.state.count == 5)
        #expect(seen == ["inc"])
    }

    @Test("refuses dispatch while middleware is being constructed")
    func refusesDispatchWhileConstructing() throws {
        let constructing: Middleware<Int> = { store in
            try store.dispatch("too early")
            return { next in next }
        }
        #expect(throws: StoreError.dispatchWhileConstructingMiddleware) {
            try createStore({ state, _ in state }, 0, applyMiddleware(constructing))
        }
    }

    @Test("a thunk for another state type is not run and reaches the store as a non-plain action")
    func mismatchedThunk() throws {
        let store = try createStore({ (state: Int, _) in state }, 0, applyMiddleware(createThunkMiddleware()))
        let foreign = Thunk<String> { _, _, _ in "never run" }
        #expect(throws: StoreError.nonPlainAction) { try store.dispatch(foreign) }
    }

    @Test("a store with middleware does not keep itself alive")
    func noRetainCycle() throws {
        weak var weakStore: Store<Int>?
        do {
            let store = try createStore(
                { state, _ in state + 1 },
                0,
                applyMiddleware(createThunkMiddleware(), middleware { _, next, action in try next(action) })
            )
            try store.dispatch("tick")
            weakStore = store
        }
        #expect(weakStore == nil)
    }
}
