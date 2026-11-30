// Adapted from reduxkotlin/redux-kotlin and reduxjs/redux (MIT); see apple/NOTICE.md.
//
//  Definitions.swift
//  BankaiUDF
//
//  Swift port of BankaiUDF's Redux core (android/BankaiUDF/.../redux/Definitions.kt,
//  js/src/udf/index.ts).
//

/// A function that returns the next state given the current one and an action.
///
/// `Action` is the store's action type, typically an `enum` handled with an exhaustive
/// `switch`. A reducer may throw; the error leaves the state unchanged and propagates
/// out of `dispatch`.
public typealias Reducer<State, Action> = (_ state: State, _ action: Action) throws -> State

/// A reducer over untyped actions: it also receives the built-in ``ActionTypes``.
public typealias AnyReducer<State> = Reducer<State, Any>

/// The dispatch function inside the middleware chain. It is untyped, as in Redux: the
/// chain carries the store's actions, ``Thunk``s and the built-in ``ActionTypes``. It
/// returns the action itself at the end of the chain, or whatever a middleware (for
/// instance the thunk middleware) returns.
public typealias Dispatcher = (_ action: Any) throws -> Any

/// A change listener, called after every dispatch.
public typealias StoreSubscriber = () -> Void

/// Removes the listener it was returned for. Calling it again is a no-op.
public typealias StoreSubscription = () -> Void

/// Creates a store from a reducer and a preloaded state.
public typealias StoreCreator<State, Action> = (
    _ reducer: @escaping Reducer<State, Action>,
    _ preloadedState: State
) throws -> Store<State, Action>

/// Takes a store creator and returns an enhanced one. `applyMiddleware(_:)` is the
/// enhancer that ships with BankaiUDF; ``Store/init(_:wrappingDispatch:)`` is how a
/// custom one wraps dispatch.
public typealias StoreEnhancer<State, Action> = (
    _ create: @escaping StoreCreator<State, Action>
) -> StoreCreator<State, Action>

/// Wraps a store's dispatch. The outer function runs once, while the middleware chain is
/// built (dispatching from it throws ``StoreError/dispatchWhileConstructingMiddleware``);
/// the returned function wraps the next dispatcher in the chain.
///
/// A middleware does not depend on the store's action type, so one middleware (a logger,
/// the thunk middleware) serves every store of its `State`.
public typealias Middleware<State> = (_ api: MiddlewareAPI<State>) throws -> (_ next: @escaping Dispatcher) -> Dispatcher

/// The actions a store dispatches by itself.
///
/// ``replace`` travels through the whole middleware chain. ``initialize`` does not: the
/// bare store inside `createStore` dispatches it before any enhancer has wrapped
/// dispatch, so no middleware sees it.
///
/// Both reach the reducer when its `Action` type can hold them: `Any` (see
/// ``AnyStore``), or a protocol that ``ActionTypes`` conforms to. A reducer over an
/// `enum` of its own never sees them.
public enum ActionTypes: String, Sendable, CaseIterable {
    /// Dispatched once when a store is created.
    case initialize = "@@bankai/INIT"
    /// Dispatched when a store's reducer is replaced.
    case replace = "@@bankai/REPLACE"
}

/// A programming error in the use of a store, reported by throwing instead of trapping.
///
/// Reading the state and subscribing or unsubscribing never throw: they are permitted at
/// any time, including from a reducer (see ``Store``).
public enum StoreError: Error, Equatable, Sendable, CustomStringConvertible {
    /// `dispatch(_:)` or `replaceReducer(_:)` was called while a reducer was running.
    case dispatchWhileReducing
    /// A ``Thunk`` reached a store that has no thunk middleware for its state type.
    case nonPlainAction
    /// An action reached the end of the middleware chain that is neither the store's
    /// `Action` type nor one of the built-in ``ActionTypes``.
    case unexpectedAction
    /// A middleware dispatched while the middleware chain was being built.
    case dispatchWhileConstructingMiddleware
    /// A middleware used its ``MiddlewareAPI`` after the store itself was released.
    case storeReleased

    public var description: String {
        switch self {
        case .dispatchWhileReducing:
            return "Reducers may not dispatch actions."
        case .nonPlainAction:
            return "Thunks must not reach the store. Apply createThunkMiddleware() for the store's state type."
        case .unexpectedAction:
            return "The action is not of the store's action type. Only middleware can dispatch other values, and none handled this one."
        case .dispatchWhileConstructingMiddleware:
            return "Dispatching while constructing your middleware is not allowed. Other middleware would not be applied to this dispatch."
        case .storeReleased:
            return "The store this middleware belongs to has been released."
        }
    }
}

/// Whether `action` can reach a bare store: anything but a ``Thunk``.
public func isPlainAction(_ action: Any) -> Bool {
    !(action is any AsyncActionMarker)
}

/// Marks actions that need middleware to be dispatched.
protocol AsyncActionMarker {}

/// Lifts a reducer over one action type into a reducer over a wider one, such as
/// `Any` or a protocol your action enums conform to. Actions of any other type leave the
/// state as it is.
public func typedReducer<State, Action, Handled>(
    _ reducer: @escaping (_ state: State, _ action: Handled) throws -> State
) -> Reducer<State, Action> {
    { state, action in
        guard let handled = action as? Handled else { return state }
        return try reducer(state, handled)
    }
}
