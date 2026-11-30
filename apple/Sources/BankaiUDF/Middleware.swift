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
public func combineReducers<State>(_ reducers: Reducer<State>...) -> Reducer<State> {
    combineReducers(reducers)
}

/// Runs `reducers` in sequence, each receiving the state the previous one returned.
public func combineReducers<State>(_ reducers: [Reducer<State>]) -> Reducer<State> {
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

/// A store enhancer that runs every dispatch through `middlewares`, first to last.
///
/// Middleware receive a view of the store that does not retain it, so the chain does not
/// keep the store alive; using that view after the store is released throws
/// ``StoreError/storeReleased``. Middleware may not dispatch while the chain is built.
public func applyMiddleware<State>(_ middlewares: Middleware<State>...) -> StoreEnhancer<State> {
    applyMiddleware(middlewares)
}

/// A store enhancer that runs every dispatch through `middlewares`, first to last.
public func applyMiddleware<State>(_ middlewares: [Middleware<State>]) -> StoreEnhancer<State> {
    { create in
        { reducer, preloadedState in
            let store = try create(reducer, preloadedState)
            let originalDispatch = store.dispatcher
            store.dispatcher = { _ in throw StoreError.dispatchWhileConstructingMiddleware }
            let view = store.weaklyForwarding()
            let chain = try middlewares.map { middleware in try middleware(view) }
            store.dispatcher = chain.reversed().reduce(originalDispatch) { next, wrap in wrap(next) }
            return store
        }
    }
}

/// Builds a middleware from one function of `(store, next, action)`.
public func middleware<State>(
    _ handle: @escaping (_ store: Store<State>, _ next: @escaping Dispatcher, _ action: Any) throws -> Any
) -> Middleware<State> {
    { store in
        { next in
            { action in try handle(store, next, action) }
        }
    }
}
