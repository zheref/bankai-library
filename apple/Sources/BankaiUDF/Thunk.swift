// Adapted from reduxkotlin/redux-kotlin and reduxjs/redux (MIT); see apple/NOTICE.md.
//
//  Thunk.swift
//  BankaiUDF
//
//  Swift port of BankaiUDF's thunk middleware (android/BankaiUDF/.../redux/Thunk.kt,
//  js/src/udf/index.ts).
//

/// An action that runs code instead of describing a change: dispatched to a store that
/// has ``createThunkMiddleware(extraArgument:)`` applied for the same `State`.
///
/// Swift cannot tell a closure apart from any other value at run time, so a thunk is
/// wrapped in this type rather than dispatched as a bare function.
public struct Thunk<State> {

    /// The thunk's body: it receives the store's dispatch, its state reader and the
    /// middleware's extra argument, and its result is what `dispatch` returns.
    public typealias Body = (
        _ dispatch: @escaping Dispatcher,
        _ getState: @escaping () throws -> State,
        _ extraArgument: Any?
    ) throws -> Any

    /// The thunk's body.
    public let body: Body

    public init(_ body: @escaping Body) {
        self.body = body
    }
}

extension Thunk: AsyncActionMarker {}

/// A ``Middleware`` that handles ``Thunk``s.
public typealias ThunkMiddleware<State> = Middleware<State>

/// Middleware that runs dispatched ``Thunk``s of `State` and passes everything else on.
///
/// - Parameter extraArgument: Handed to every thunk as its third argument, typically a
///   dependency container.
public func createThunkMiddleware<State>(extraArgument: Any? = nil) -> ThunkMiddleware<State> {
    { store in
        { next in
            { action in
                guard let thunk = action as? Thunk<State> else { return try next(action) }
                return try thunk.body(store.dispatch, store.getState, extraArgument)
            }
        }
    }
}
