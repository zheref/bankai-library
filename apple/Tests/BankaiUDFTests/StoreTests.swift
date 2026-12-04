//
//  StoreTests.swift
//  BankaiUDFTests
//
//  Ported from js/test/udf.test.ts, the behavioural spec of the TypeScript port, then
//  extended for the Swift API: typed actions, what throws and what is permitted.
//

import Testing
import BankaiUDF

private struct Counter: Equatable {
    var count = 0
    var log: [String] = []
}

private enum CounterAction: Equatable {
    case inc(by: Int)
    case reset
}

/// An untyped reducer: handles the counter's own actions and logs the built-in ones.
private func counter(_ state: Counter, _ action: Any) -> Counter {
    var state = state
    switch action {
    case let builtIn as ActionTypes:
        state.log.append(builtIn.rawValue)
    case let action as CounterAction:
        state = typedCounter(state, action)
    default:
        break
    }
    return state
}

/// A typed reducer: it only ever sees `CounterAction`.
private func typedCounter(_ state: Counter, _ action: CounterAction) -> Counter {
    var state = state
    switch action {
    case .inc(let by): state.count += by
    case .reset: state.count = 0
    }
    return state
}

private struct Empty {}
private struct Boom: Error, Equatable {}

/// A protocol of actions that the built-in ones join, so a typed reducer receives them.
private protocol AppAction {}
extension ActionTypes: AppAction {}
private struct Rename: AppAction { let name: String }

// MARK: - createStore

@Suite("createStore")
struct CreateStoreTests {

    @Test("an untyped store dispatches INIT on creation and reduces actions")
    func initAndReduce() throws {
        let store: AnyStore<Counter> = try createStore(counter, Counter())
        #expect(store.state.log == ["@@bankai/INIT"])
        try store.dispatch(CounterAction.inc(by: 2))
        #expect(store.getState().count == 2)
    }

    @Test("a typed store reduces its own actions and never shows the built-in ones to the reducer")
    func typedStore() throws {
        var seen: [CounterAction] = []
        let store = try createStore({ (state: Counter, action: CounterAction) in
            seen.append(action)
            return typedCounter(state, action)
        }, Counter())
        try store.dispatch(.inc(by: 3))
        try store.replaceReducer(typedCounter)
        try store.dispatch(.reset)
        #expect(store.state.count == 0)
        #expect(seen == [.inc(by: 3)])
    }

    @Test("a typed reducer over a protocol also receives the built-in actions conforming to it")
    func protocolTypedStore() throws {
        let store = try createStore({ (names: [String], action: any AppAction) in
            switch action {
            case let builtIn as ActionTypes: return names + [builtIn.rawValue]
            case let rename as Rename: return names + [rename.name]
            default: return names
            }
        }, [String]())
        try store.dispatch(Rename(name: "a"))
        #expect(store.state == ["@@bankai/INIT", "a"])
    }

    @Test("notifies subscribers and stops after unsubscribing (twice is a no-op)")
    func subscribeAndUnsubscribe() throws {
        let store = try createStore(typedCounter, Counter())
        var calls = 0
        let unsubscribe = store.subscribe { calls += 1 }
        try store.dispatch(.inc(by: 1))
        unsubscribe()
        unsubscribe()
        try store.dispatch(.inc(by: 1))
        #expect(calls == 1)
    }

    @Test("a state read from inside a reducer returns the state from before that reduce")
    func readsStateFromReducer() throws {
        var store: AnyStore<Int>?
        var peeked: Int?
        store = try createStore({ (state: Int, action: Any) in
            if action as? String == "peek" { peeked = store?.state }
            return state + 1
        }, 0)
        try store?.dispatch("peek")
        #expect(peeked == 1)
        #expect(store?.state == 2)
    }

    @Test("subscribing and unsubscribing from inside a reducer take effect from the next dispatch")
    func subscriptionChangesFromReducer() throws {
        var store: AnyStore<Int>?
        var early = 0
        var late = 0
        var unsubscribeEarly: StoreSubscription?
        store = try createStore({ (state: Int, action: Any) in
            if action as? String == "swap" {
                unsubscribeEarly?()
                store?.subscribe { late += 1 }
            }
            return state
        }, 0)
        unsubscribeEarly = store?.subscribe { early += 1 }
        try store?.dispatch("swap")
        #expect((early, late) == (1, 0))
        try store?.dispatch("tick")
        #expect((early, late) == (1, 1))
    }

    @Test("refuses a dispatch from inside a reducer instead of losing state")
    func refusesDispatchFromReducer() throws {
        var store: AnyStore<Int>?
        store = try createStore({ (state: Int, action: Any) in
            if action as? String == "outer" { try store?.dispatch("inner") }
            return action as? String == "inner" ? state + 100 : state + 1
        }, 0)
        let before = try #require(store?.state)
        #expect(throws: StoreError.dispatchWhileReducing) { try store?.dispatch("outer") }
        #expect(store?.state == before)
    }

    @Test("refuses replaceReducer from inside a reducer and keeps the old reducer")
    func refusesReplaceReducerFromReducer() throws {
        var store: AnyStore<Int>?
        store = try createStore({ (state: Int, action: Any) in
            if action as? String == "swap" { try store?.replaceReducer { _, _ in -1 } }
            return state + 1
        }, 0)
        #expect(throws: StoreError.dispatchWhileReducing) { try store?.dispatch("swap") }
        try store?.dispatch("tick")
        #expect(store?.state == 2)
    }

    @Test("a reducer that throws leaves the state unchanged, notifies no one, and the next dispatch works")
    func throwingReducer() throws {
        let store = try createStore({ (state: Int, action: Int) in
            if action < 0 { throw Boom() }
            return state + action
        }, 0)
        var calls = 0
        store.subscribe { calls += 1 }
        try store.dispatch(2)
        #expect(throws: Boom()) { try store.dispatch(-1) }
        #expect(store.state == 2)
        #expect(calls == 1)
        try store.dispatch(3)
        #expect(store.state == 5)
        #expect(calls == 2)
    }

    @Test("snapshots listeners: a listener added during a dispatch runs from the next one")
    func snapshotsListeners() throws {
        let store = try createStore(typedCounter, Counter())
        var late = 0
        var subscribedLate = false
        store.subscribe {
            if !subscribedLate {
                subscribedLate = true
                store.subscribe { late += 1 }
            }
        }
        try store.dispatch(.inc(by: 1))
        #expect(late == 0)
        try store.dispatch(.inc(by: 1))
        #expect(late == 1)
    }

    @Test("a listener's own dispatch takes a fresh snapshot; the outer dispatch finishes its own")
    func nestedDispatchFromListener() throws {
        // Counts dispatches; INIT already made it 1.
        let store: AnyStore<Int> = try createStore({ state, _ in state + 1 }, 0)
        var log: [String] = []
        var unsubscribeB: StoreSubscription?
        var nested = false
        store.subscribe {
            log.append("A\(store.state)")
            guard !nested else { return }
            nested = true
            unsubscribeB?()
            store.subscribe { log.append("C\(store.state)") }
            try? store.dispatch("inner")
        }
        unsubscribeB = store.subscribe { log.append("B\(store.state)") }
        try store.dispatch("outer")
        // The inner dispatch sees A and the new C, not the removed B; the outer one then
        // still calls B, which was in its snapshot, and not C, which was not.
        #expect(log == ["A2", "A3", "C3", "B3"])
    }

    @Test("dispatches REPLACE when the reducer is replaced")
    func replaceReducer() throws {
        let store: AnyStore<Counter> = try createStore(counter, Counter())
        try store.replaceReducer(counter)
        #expect(store.state.log == ["@@bankai/INIT", "@@bankai/REPLACE"])
    }

    @Test("when dispatching REPLACE throws, the new reducer stays installed")
    func replaceReducerThatThrows() throws {
        let store: AnyStore<Int> = try createStore({ state, _ in state + 1 }, 0)
        #expect(throws: Boom()) {
            try store.replaceReducer { state, action in
                if action is ActionTypes { throw Boom() }
                return state + 10
            }
        }
        #expect(store.state == 1)
        try store.dispatch("tick")
        #expect(store.state == 11)

        var failReplace = true
        let refuser = middleware { (_: MiddlewareAPI<Counter>, next, action) in
            if failReplace, action as? ActionTypes == .replace { throw Boom() }
            return try next(action)
        }
        let typed = try createStore(typedCounter, Counter(), applyMiddleware(refuser))
        #expect(throws: Boom()) {
            try typed.replaceReducer { state, _ in Counter(count: state.count - 1) }
        }
        failReplace = false
        try typed.dispatch(.reset)
        #expect(typed.state.count == -1)
    }

    @Test("dispatch returns the action it was given")
    func dispatchReturnsAction() throws {
        let store: AnyStore<Counter> = try createStore(counter, Counter())
        #expect(try store.dispatch("anything") as? String == "anything")
    }

    @Test("a thunk without thunk middleware is refused as a non-plain action")
    func refusesThunkWithoutMiddleware() throws {
        let typed = try createStore(typedCounter, Counter())
        #expect(throws: StoreError.nonPlainAction) {
            try typed.dispatch(Thunk { _, _, _ in "never run" })
        }
        let untyped: AnyStore<Int> = try createStore({ state, _ in state }, 0)
        #expect(throws: StoreError.nonPlainAction) {
            try untyped.dispatch(Thunk<Int, Any> { _, _, _ in "never run" })
        }
    }

    @Test("isPlainAction is false for thunks only")
    func plainActions() {
        #expect(isPlainAction(CounterAction.reset))
        #expect(isPlainAction("a string"))
        #expect(isPlainAction(ActionTypes.initialize))
        #expect(isPlainAction({ (x: Int) in x }))
        #expect(!isPlainAction(Thunk<Int, Any> { _, _, _ in () }))
        #expect(!isPlainAction(Thunk<Counter, CounterAction> { _, _, _ in () }))
    }
}

// MARK: - combineReducers / compose / typedReducer

@Suite("combineReducers / compose")
struct CombineAndComposeTests {

    @Test("runs reducers in sequence (BankaiUDF semantics)")
    func combinesInSequence() throws {
        let double: AnyReducer<Int> = { state, _ in state * 2 }
        let addOne: AnyReducer<Int> = { state, _ in state + 1 }
        #expect(try combineReducers(double, addOne)(3, Empty()) == 7)

        let typed = combineReducers(typedCounter, typedCounter)
        #expect(try typed(Counter(), .inc(by: 1)).count == 2)
    }

    @Test("composes right to left")
    func composesRightToLeft() {
        #expect(compose({ (x: Int) in x * 2 }, { (x: Int) in x + 1 })(3) == 8)
        #expect(compose([(Int) -> Int]())(3) == 3)
    }

    @Test("typedReducer handles its own action type and passes the rest through")
    func typedReducerFilters() throws {
        let reducer: AnyReducer<Int> = typedReducer { (state: Int, action: CounterAction) in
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

    @Test("runs middleware in order and lets typed thunks dispatch actions and thunks")
    func middlewareAndThunks() throws {
        var seen: [String] = []
        let logger = middleware { (api: MiddlewareAPI<Counter>, next, action) in
            if case .inc? = action as? CounterAction { seen.append("inc at \(try api.state.count)") }
            return try next(action)
        }
        let store = try createStore(
            typedCounter,
            Counter(),
            applyMiddleware(createThunkMiddleware(extraArgument: "extra"), logger)
        )
        var extra: Any?
        let addOne = Thunk<Counter, CounterAction> { dispatch, _, _ in
            try dispatch(.inc(by: 1))
        }
        let result = try store.dispatch(Thunk { dispatch, getState, argument in
            extra = argument
            try dispatch(.inc(by: try getState().count + 5))
            try dispatch(addOne)
            return "done"
        })
        #expect(result as? String == "done")
        #expect(extra as? String == "extra")
        #expect(store.state.count == 6)
        #expect(seen == ["inc at 0", "inc at 5"])
    }

    @Test("a middleware that (un)subscribes before next changes who that same action notifies")
    func middlewareSubscribesBeforeNext() throws {
        var early = 0
        var late = 0
        var store: Store<Counter, CounterAction>?
        var unsubscribeEarly: StoreSubscription?
        var swapped = false
        let swapper = middleware { (_: MiddlewareAPI<Counter>, next, action) in
            if !swapped, action as? CounterAction == .reset {
                swapped = true
                unsubscribeEarly?()
                store?.subscribe { late += 1 }
            }
            return try next(action)
        }
        store = try createStore(typedCounter, Counter(), applyMiddleware(swapper))
        unsubscribeEarly = store?.subscribe { early += 1 }
        try store?.dispatch(.inc(by: 1))
        #expect((early, late) == (1, 0))
        try store?.dispatch(.reset)
        #expect((early, late) == (1, 1))
    }

    @Test("middleware sees REPLACE but never INIT, which the bare store dispatches first")
    func middlewareSeesReplaceNotInit() throws {
        var seen: [ActionTypes] = []
        let recorder = middleware { (_: MiddlewareAPI<Counter>, next, action) in
            if let builtIn = action as? ActionTypes { seen.append(builtIn) }
            return try next(action)
        }
        let store: AnyStore<Counter> = try createStore(counter, Counter(), applyMiddleware(recorder))
        #expect(store.state.log == ["@@bankai/INIT"])
        #expect(seen.isEmpty)
        try store.replaceReducer(counter)
        #expect(seen == [.replace])
        #expect(store.state.log == ["@@bankai/INIT", "@@bankai/REPLACE"])
    }

    @Test("refuses dispatch while middleware is being constructed")
    func refusesDispatchWhileConstructing() throws {
        let constructing: Middleware<Int> = { api in
            try api.dispatch("too early")
            return { next in next }
        }
        #expect(throws: StoreError.dispatchWhileConstructingMiddleware) {
            try createStore({ (state: Int, _: Any) in state }, 0, applyMiddleware(constructing))
        }
    }

    @Test("a thunk for another state type is not run and reaches the store as a non-plain action")
    func mismatchedThunk() throws {
        let store: AnyStore<Int> = try createStore({ state, _ in state }, 0, applyMiddleware(createThunkMiddleware()))
        let foreign = Thunk<String, Any> { _, _, _ in "never run" }
        #expect(throws: StoreError.nonPlainAction) { try store.dispatch(foreign) }
    }

    @Test("an action of another type reaching a typed store is refused")
    func unexpectedAction() throws {
        let smuggler = middleware { (_: MiddlewareAPI<Counter>, next, action) in
            try next(action as? CounterAction == .reset ? "not a counter action" : action)
        }
        let store = try createStore(typedCounter, Counter(), applyMiddleware(smuggler))
        #expect(throws: StoreError.unexpectedAction) { try store.dispatch(.reset) }
        try store.dispatch(.inc(by: 1))
        #expect(store.state.count == 1)
    }

    @Test("a reducer cannot dispatch through any entry into the chain: no middleware or thunk runs")
    func refusesChainDispatchFromReducer() throws {
        var api: MiddlewareAPI<Int>?
        var thunkDispatch: ThunkDispatch<Int, Any>?
        var store: AnyStore<Int>?
        var thunkRan = false
        var seen: [String] = []
        let recorder = middleware { (received: MiddlewareAPI<Int>, next, action) in
            api = received
            seen.append(action is Thunk<Int, Any> ? "thunk" : "\(action)")
            return try next(action)
        }
        let nested = Thunk<Int, Any> { _, _, _ in
            thunkRan = true
            return ()
        }
        store = try createStore({ (state: Int, action: Any) in
            switch action as? String {
            case "store thunk": try store?.dispatch(nested)
            case "store action": try store?.dispatch("inner")
            case "api thunk": try api?.dispatch(nested)
            case "api action": try api?.dispatch("inner")
            case "thunk dispatch thunk": try thunkDispatch?(nested)
            case "thunk dispatch action": try thunkDispatch?("inner")
            default: break
            }
            return state + 1
        }, 0, applyMiddleware(recorder, createThunkMiddleware()))
        try store?.dispatch(Thunk<Int, Any> { dispatch, _, _ in
            thunkDispatch = dispatch
            return ()
        })

        let routes = [
            "store thunk", "store action", "api thunk", "api action",
            "thunk dispatch thunk", "thunk dispatch action",
        ]
        for route in routes {
            let before = try #require(store?.state)
            #expect(throws: StoreError.dispatchWhileReducing, "\(route)") { try store?.dispatch(route) }
            #expect(store?.state == before, "\(route)")
        }
        #expect(!thunkRan)
        #expect(seen == ["thunk"] + routes)
    }

    @Test("a store with middleware does not keep itself alive")
    func noRetainCycle() throws {
        weak var weakStore: AnyStore<Int>?
        do {
            let store: AnyStore<Int> = try createStore(
                { state, _ in state + 1 },
                0,
                applyMiddleware(createThunkMiddleware(), middleware { _, next, action in try next(action) })
            )
            try store.dispatch("tick")
            weakStore = store
        }
        #expect(weakStore == nil)
    }

    @Test("the middleware API throws storeReleased once the store is gone")
    func releasedStore() throws {
        var api: MiddlewareAPI<Int>?
        var thunkDispatch: ThunkDispatch<Int, Int>?
        var thunkGetState: (() throws -> Int)?
        let keeper: Middleware<Int> = { received in
            api = received
            return { next in next }
        }
        do {
            let store = try createStore(
                { (state: Int, action: Int) in state + action },
                0,
                applyMiddleware(createThunkMiddleware(), keeper)
            )
            try store.dispatch(Thunk { dispatch, getState, _ in
                thunkDispatch = dispatch
                thunkGetState = getState
                return ()
            })
            try thunkDispatch?(2)
            #expect(try api?.state == 2)
            #expect(try thunkGetState?() == 2)
        }
        #expect(throws: StoreError.storeReleased) { try api?.dispatch(1) }
        #expect(throws: StoreError.storeReleased) { try api?.getState() }
        #expect(throws: StoreError.storeReleased) { try thunkDispatch?(1) }
        #expect(throws: StoreError.storeReleased) { try thunkGetState?() }
    }

    @Test("a custom enhancer wraps dispatch, and composes with applyMiddleware either way")
    func customEnhancer() throws {
        var log: [String] = []
        func logging(_ tag: String) -> StoreEnhancer<Counter, CounterAction> {
            { create in
                { reducer, preloadedState in
                    let base = try create(reducer, preloadedState)
                    return Store(base) { next in
                        { action in
                            log.append("\(tag) \(action is Thunk<Counter, CounterAction> ? "thunk" : "action")")
                            return try next(action)
                        }
                    }
                }
            }
        }
        let addTwo = Thunk<Counter, CounterAction> { dispatch, _, _ in try dispatch(.inc(by: 2)) }

        let plain = try createStore(typedCounter, Counter(), logging("plain"))
        try plain.dispatch(.inc(by: 1))
        #expect(plain.state.count == 1)
        #expect(log == ["plain action"])

        log = []
        let outside = try createStore(
            typedCounter,
            Counter(),
            compose(logging("outside"), applyMiddleware(createThunkMiddleware()))
        )
        try outside.dispatch(addTwo)
        #expect(outside.state.count == 2)
        #expect(log == ["outside thunk"])

        log = []
        let inside = try createStore(
            typedCounter,
            Counter(),
            compose(applyMiddleware(createThunkMiddleware()), logging("inside"))
        )
        try inside.dispatch(addTwo)
        #expect(inside.state.count == 2)
        #expect(log == ["inside action"])
    }
}
