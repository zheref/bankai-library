// Adapted from reduxkotlin/redux-kotlin and reduxjs/redux (MIT); see apple/NOTICE.md.
//
//  Thunk.swift
//  BankaiUDF
//
//  Swift port of BankaiUDF's thunk middleware (android/BankaiUDF/.../redux/Thunk.kt,
//  js/src/udf/index.ts).
//

/// An action that runs code instead of describing a change, dispatched with
/// ``Store/dispatch(_:)-(Thunk<State,Action>)`` to a store that has
/// ``createThunkMiddleware(extraArgument:)`` applied for the same `State`.
///
/// Swift cannot tell a closure apart from any other value at run time, so a thunk is
/// wrapped in this type rather than dispatched as a bare function. The body runs inline,
/// inside `dispatch`; for async work it starts a `Task` (see ``Store``'s concurrency
/// notes).
public struct Thunk<State, Action> {

    /// The thunk's body: it receives a typed dispatch, the store's state reader and the
    /// middleware's extra argument, and its result is what `dispatch` returns.
    /// `getState` throws only ``StoreError/storeReleased``, once the store is gone.
    public typealias Body = (
        _ dispatch: ThunkDispatch<State, Action>,
        _ getState: @escaping () throws -> State,
        _ extraArgument: Any?
    ) throws -> Any

    /// The thunk's body.
    public let body: Body

    public init(_ body: @escaping Body) {
        self.body = body
    }
}

/// The dispatch a ``Thunk`` receives: the store's whole middleware chain, typed to the
/// store's actions and thunks. Call it like a function: `try dispatch(.loaded(items))`.
public struct ThunkDispatch<State, Action> {
    private let dispatcher: Dispatcher

    init(_ dispatcher: @escaping Dispatcher) {
        self.dispatcher = dispatcher
    }

    /// Dispatches an action.
    /// - Throws: ``StoreError/storeReleased`` once the store is gone,
    ///   ``StoreError/dispatchWhileReducing`` when called from a reducer (before any
    ///   middleware runs), and anything the chain or the reducer throws.
    @discardableResult
    public func callAsFunction(_ action: Action) throws -> Any {
        try dispatcher(action)
    }

    /// Dispatches another thunk; it throws as dispatching an action does, and a thunk
    /// refused from a reducer never runs.
    @discardableResult
    public func callAsFunction(_ thunk: Thunk<State, Action>) throws -> Any {
        try dispatcher(thunk)
    }
}

/// A thunk whose state type is only known once it meets a middleware.
protocol ThunkRunner: AsyncActionMarker {
    /// Runs the thunk against `api` and returns its result, or returns `nil` without
    /// running it when `api` is for another state type.
    func run<S>(with api: MiddlewareAPI<S>, extraArgument: Any?) throws -> Any?
}

extension Thunk: ThunkRunner {
    func run<S>(with api: MiddlewareAPI<S>, extraArgument: Any?) throws -> Any? {
        guard let api = api as? MiddlewareAPI<State> else { return nil }
        return .some(try body(ThunkDispatch(api.dispatch), api.getState, extraArgument))
    }
}

/// A ``Middleware`` that handles ``Thunk``s.
public typealias ThunkMiddleware<State> = Middleware<State>

/// Middleware that runs dispatched ``Thunk``s of `State` and passes everything else on.
/// A thunk for another state type is not run: it reaches the store, which throws
/// ``StoreError/nonPlainAction``.
///
/// - Parameter extraArgument: Handed to every thunk as its third argument, typically a
///   dependency container.
public func createThunkMiddleware<State>(extraArgument: Any? = nil) -> ThunkMiddleware<State> {
    { api in
        { next in
            { action in
                if let thunk = action as? any ThunkRunner,
                   let result = try thunk.run(with: api, extraArgument: extraArgument) {
                    return result
                }
                return try next(action)
            }
        }
    }
}
