// Adapted from reduxkotlin/redux-kotlin and reduxjs/redux (MIT); see apple/NOTICE.md.
//
//  Middleware.swift
//  BankaiUDF
//
//  Swift port of BankaiUDF's `applyMiddleware`, `combineReducers` and `compose`
//  (android/BankaiUDF/.../redux/ApplyMiddleware.kt, CombineReducers.kt, Compose.kt,
//  Definitions.kt; js/src/udf/index.ts).
//

/// Runs `reducers` in sequence, each receiving the state the previous one returned.
/// This is BankaiUDF's semantics, not redux.js's keyed `combineReducers`.
public func combineReducers<State, Action>(_ reducers: Reducer<State, Action>...) -> Reducer<State, Action> {
    combineReducers(reducers)
}

/// Runs `reducers` in sequence, each receiving the state the previous one returned.
public func combineReducers<State, Action>(_ reducers: [Reducer<State, Action>]) -> Reducer<State, Action> {
    { state, action in
        try reducers.reduce(state) { state, reducer in try reducer(state, action) }
    }
}

/// Composes single-argument functions right to left: `compose(f, g)(x)` is `f(g(x))`.
public func compose<T>(_ functions: (T) -> T...) -> (T) -> T {
    compose(functions)
}

/// Composes single-argument functions right to left: `compose([f, g])(x)` is `f(g(x))`.
public func compose<T>(_ functions: [(T) -> T]) -> (T) -> T {
    { value in functions.reversed().reduce(value) { value, function in function(value) } }
}

/// What a ``Middleware`` gets instead of the store, as in Redux: the full dispatch chain
/// and the state.
///
/// It does not keep the store alive. Once the store is released, both throw
/// ``StoreError/storeReleased``; an async thunk that outlives its store sees that error.
public struct MiddlewareAPI<State> {
    private let dispatchAction: Dispatcher
    private let readState: () throws -> State

    init(dispatch: @escaping Dispatcher, getState: @escaping () throws -> State) {
        self.dispatchAction = dispatch
        self.readState = getState
    }

    /// Dispatches through the whole middleware chain, this middleware included.
    /// - Throws: ``StoreError/dispatchWhileConstructingMiddleware`` while the chain is
    ///   built, ``StoreError/storeReleased`` once the store is gone,
    ///   ``StoreError/dispatchWhileReducing`` when called from a reducer (before any
    ///   middleware runs), and anything the chain or the reducer throws.
    @discardableResult
    public func dispatch(_ action: Any) throws -> Any {
        try dispatchAction(action)
    }

    /// Reads the store's state.
    /// - Throws: ``StoreError/storeReleased`` once the store is gone.
    public func getState() throws -> State {
        try readState()
    }

    /// The store's state: ``getState()``.
    public var state: State {
        get throws { try readState() }
    }
}

/// A store enhancer that runs every dispatch through `middlewares`, first to last.
///
/// Middleware receive a ``MiddlewareAPI`` that does not retain the store, so the chain
/// does not keep the store alive. Middleware may not dispatch while the chain is built.
public func applyMiddleware<State, Action>(_ middlewares: Middleware<State>...) -> StoreEnhancer<State, Action> {
    applyMiddleware(middlewares)
}

/// A store enhancer that runs every dispatch through `middlewares`, first to last.
public func applyMiddleware<State, Action>(_ middlewares: [Middleware<State>]) -> StoreEnhancer<State, Action> {
    { create in
        { reducer, preloadedState in
            let store = try create(reducer, preloadedState)
            let chain = DispatchChain()
            let core = store.core
            let api = MiddlewareAPI<State>(
                dispatch: { [weak chain, weak core] action in
                    guard let chain, let core else { throw StoreError.storeReleased }
                    try core.ensureNotReducing()
                    return try chain.dispatch(action)
                },
                getState: { [weak core] in
                    guard let core else { throw StoreError.storeReleased }
                    return core.state
                }
            )
            let wrappers = try middlewares.map { middleware in try middleware(api) }
            return Store(store) { next in
                chain.dispatch = compose(wrappers)(next)
                return { [chain] action in try chain.dispatch(action) }
            }
        }
    }
}

/// The composed middleware chain. Only the store holds it strongly; the
/// ``MiddlewareAPI`` holds it weakly, which is what breaks the cycle through the chain.
private final class DispatchChain {
    var dispatch: Dispatcher = { _ in throw StoreError.dispatchWhileConstructingMiddleware }
}

/// Builds a middleware from one function of `(api, next, action)`.
public func middleware<State>(
    _ handle: @escaping (_ api: MiddlewareAPI<State>, _ next: @escaping Dispatcher, _ action: Any) throws -> Any
) -> Middleware<State> {
    { api in
        { next in
            { action in try handle(api, next, action) }
        }
    }
}
