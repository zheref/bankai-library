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
/// Actions are untyped (`Any`), as in the Kotlin `Store<State>`: one store receives the
/// built-in ``ActionTypes``, the app's own actions and, through middleware, ``Thunk``s.
/// Use ``typedReducer(_:)`` to write a reducer over one action type, such as an enum.
/// A reducer may throw; the error leaves the state unchanged and propagates out of
/// `dispatch`.
public typealias Reducer<State> = (_ state: State, _ action: Any) throws -> State

/// Dispatches an action and returns a result: the action itself for a bare store, or
/// whatever a middleware (for instance a thunk) returns.
public typealias Dispatcher = (_ action: Any) throws -> Any

/// A change listener, called after every dispatch.
public typealias StoreSubscriber = () -> Void

/// Removes the listener it was returned for. Calling it again is a no-op.
public typealias StoreSubscription = () throws -> Void

/// Creates a store from a reducer and a preloaded state.
public typealias StoreCreator<State> = (_ reducer: @escaping Reducer<State>, _ preloadedState: State) throws -> Store<State>

/// Takes a store creator and returns an enhanced one. `applyMiddleware(_:)`
/// is the enhancer that ships with BankaiUDF.
public typealias StoreEnhancer<State> = (_ create: @escaping StoreCreator<State>) -> StoreCreator<State>

/// Wraps a store's dispatch. The outer function runs once, while the middleware chain is
/// built (dispatching from it throws ``StoreError/dispatchWhileConstructingMiddleware``);
/// the returned function wraps the next dispatcher in the chain.
public typealias Middleware<State> = (_ store: Store<State>) throws -> (_ next: @escaping Dispatcher) -> Dispatcher

/// The actions a store dispatches by itself.
public enum ActionTypes: String, Sendable, CaseIterable {
    /// Dispatched once when a store is created, so every reducer returns its initial state.
    case initialize = "@@bankai/INIT"
    /// Dispatched when a store's reducer is replaced.
    case replace = "@@bankai/REPLACE"
}

/// A misuse of the store, reported by throwing instead of trapping so callers can recover.
public enum StoreError: Error, Equatable, Sendable, CustomStringConvertible {
    /// `getState()` was called while a reducer was running.
    case getStateWhileReducing
    /// `subscribe(_:)` was called while a reducer was running.
    case subscribeWhileReducing
    /// A subscription was cancelled while a reducer was running.
    case unsubscribeWhileReducing
    /// `dispatch(_:)` was called while a reducer was running.
    case dispatchWhileReducing
    /// A ``Thunk`` reached a store that has no thunk middleware for its state type.
    case nonPlainAction
    /// A middleware dispatched while the middleware chain was being built.
    case dispatchWhileConstructingMiddleware
    /// A middleware used its store after the store itself was released.
    case storeReleased

    public var description: String {
        switch self {
        case .getStateWhileReducing:
            return "You may not call store.getState() while the reducer is executing. The reducer has already received the state as an argument."
        case .subscribeWhileReducing:
            return "You may not call store.subscribe() while the reducer is executing."
        case .unsubscribeWhileReducing:
            return "You may not unsubscribe from a store listener while the reducer is executing."
        case .dispatchWhileReducing:
            return "Reducers may not dispatch actions."
        case .nonPlainAction:
            return "Thunks must not reach the store. Apply createThunkMiddleware() for the store's state type."
        case .dispatchWhileConstructingMiddleware:
            return "Dispatching while constructing your middleware is not allowed. Other middleware would not be applied to this dispatch."
        case .storeReleased:
            return "The store this middleware belongs to has been released."
        }
    }
}

/// Whether `action` can be dispatched to a bare store: anything but a ``Thunk``.
public func isPlainAction(_ action: Any) -> Bool {
    !(action is any AsyncActionMarker)
}

/// Marks actions that need middleware to be dispatched.
protocol AsyncActionMarker {}

/// Builds a reducer over one action type. Actions of any other type leave the state as
/// it is, which suits an `enum` of actions handled with an exhaustive `switch`.
public func typedReducer<State, Action>(
    _ reducer: @escaping (_ state: State, _ action: Action) throws -> State
) -> Reducer<State> {
    { state, action in
        guard let typed = action as? Action else { return state }
        return try reducer(state, typed)
    }
}
