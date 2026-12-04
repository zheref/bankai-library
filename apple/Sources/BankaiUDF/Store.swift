// Adapted from reduxkotlin/redux-kotlin and reduxjs/redux (MIT); see apple/NOTICE.md.
//
//  Store.swift
//  BankaiUDF
//
//  Swift port of BankaiUDF's `createStore` (android/BankaiUDF/.../redux/CreateStore.kt,
//  js/src/udf/index.ts).
//

/// Holds a state tree. The only way to change it is ``dispatch(_:)-(Action)``.
///
/// `Action` is the type the store's reducer handles. ``AnyStore`` is the untyped form,
/// whose reducer receives any value, the built-in ``ActionTypes`` included.
///
/// ## Concurrency
///
/// A store is **not thread-safe and not `Sendable`**, like the Kotlin `createStore`: it
/// belongs to the isolation domain that created it (typically the main actor, or one
/// actor of yours) and must only be used from there. The compiler enforces this in the
/// Swift 6 language mode, because the store cannot cross an isolation boundary. Work
/// that finishes elsewhere, such as a `Task` started by a thunk, has to hop back to the
/// store's isolation before it dispatches: build the thunk in that isolation (for
/// instance in a `@MainActor` function) and a `Task` it starts inherits it.
///
/// ## What throws
///
/// Reading ``state``, ``subscribe(_:)`` and unsubscribing never throw and are permitted
/// at any time. From inside a reducer, ``state`` returns the state from before that
/// reduce, and a listener added or removed takes effect from the next dispatch. Only
/// ``dispatch(_:)-(Action)`` and ``replaceReducer(_:)`` throw: a reducer or a middleware
/// may throw, and they refuse to run from inside a reducer
/// (``StoreError/dispatchWhileReducing``). That refusal comes before any middleware runs,
/// through every entry into the dispatch chain: this store's `dispatch`, a
/// ``MiddlewareAPI``'s and a ``ThunkDispatch``, so a reducer cannot start a thunk either.
public final class Store<State, Action> {

    /// The state, listeners and reducer, shared with every store that wraps this one.
    let core: StoreCore<State, Action>

    /// The head of the dispatch chain behind ``dispatch(_:)-(Action)``. Fixed at
    /// creation: an enhancer that wraps dispatch returns a new store
    /// (``init(_:wrappingDispatch:)``) instead of mutating this one.
    let dispatcher: Dispatcher

    init(core: StoreCore<State, Action>, dispatcher: @escaping Dispatcher) {
        self.core = core
        self.dispatcher = dispatcher
    }

    /// Creates a store that shares `base`'s state, listeners and reducer, and dispatches
    /// through `wrap(next)`, where `next` is `base`'s dispatch. This is how a custom
    /// ``StoreEnhancer`` decorates the store it creates; `applyMiddleware(_:)` is built
    /// the same way.
    public convenience init(
        _ base: Store<State, Action>,
        wrappingDispatch wrap: (_ next: @escaping Dispatcher) -> Dispatcher
    ) {
        self.init(core: base.core, dispatcher: wrap(base.dispatcher))
    }

    /// The current state. Never throws; from inside a reducer it is the state from
    /// before that reduce.
    public var state: State {
        core.state
    }

    /// The current state: ``state``.
    public func getState() -> State {
        core.state
    }

    /// Dispatches an action through the middleware chain to the reducer.
    /// - Returns: The action for a bare store, or what the middleware chain returns.
    /// - Throws: ``StoreError/dispatchWhileReducing`` when called from a reducer, before
    ///   any middleware runs, and anything the reducer or a middleware throws. A reducer
    ///   that throws leaves the state unchanged and notifies no listener.
    @discardableResult
    public func dispatch(_ action: Action) throws -> Any {
        try core.ensureNotReducing()
        return try dispatcher(action)
    }

    /// Dispatches a ``Thunk``; the store needs ``createThunkMiddleware(extraArgument:)``.
    /// - Returns: What the thunk's body returns.
    /// - Throws: ``StoreError/dispatchWhileReducing`` when called from a reducer, before
    ///   any middleware or the thunk runs; ``StoreError/nonPlainAction`` when no thunk
    ///   middleware handled it; and anything the thunk throws.
    @discardableResult
    public func dispatch(_ thunk: Thunk<State, Action>) throws -> Any {
        try core.ensureNotReducing()
        return try dispatcher(thunk)
    }

    /// Adds a change listener, called after every dispatch.
    ///
    /// Listeners are snapshotted when the action reaches the reducer, at the end of the
    /// middleware chain, and a dispatch notifies exactly that snapshot:
    /// - A listener added or removed from a reducer or from a listener takes effect
    ///   from the next dispatch.
    /// - A middleware that adds or removes a listener before it calls `next(action)`, or
    ///   a thunk before it dispatches, changes who that same action notifies.
    /// - A dispatch made from a listener is a new dispatch, with its own snapshot taken
    ///   then. The outer dispatch goes on to call the rest of its own snapshot,
    ///   including a listener removed in the meantime.
    /// - Returns: A function that removes the listener; calling it twice is a no-op.
    @discardableResult
    public func subscribe(_ listener: @escaping StoreSubscriber) -> StoreSubscription {
        core.subscribe(listener)
    }

    /// Replaces the reducer and dispatches ``ActionTypes/replace`` through the
    /// middleware chain.
    ///
    /// The swap happens before the dispatch and is not undone: when dispatching
    /// ``ActionTypes/replace`` throws, the new reducer stays installed, and the state is
    /// whatever that failed dispatch left.
    /// - Throws: ``StoreError/dispatchWhileReducing`` when called from a reducer, before
    ///   anything is swapped, and anything the new reducer or a middleware throws for
    ///   ``ActionTypes/replace``.
    public func replaceReducer(_ next: @escaping Reducer<State, Action>) throws {
        try core.replaceReducer(next)
        _ = try dispatcher(ActionTypes.replace)
    }
}

/// A store over untyped actions: its reducer receives any value, the built-in
/// ``ActionTypes`` included, as the Kotlin `Store<State>` does.
public typealias AnyStore<State> = Store<State, Any>

/// A store is confined to the isolation domain that created it; see ``Store``.
@available(*, unavailable)
extension Store: Sendable {}

/// Creates a store holding the state tree, then dispatches ``ActionTypes/initialize``.
///
/// The bare store dispatches ``ActionTypes/initialize`` before an enhancer wraps it, so
/// middleware never sees it; ``Store/replaceReducer(_:)``'s ``ActionTypes/replace``
/// does go through the middleware chain.
///
/// - Parameters:
///   - reducer: Returns the next state given the current one and an action.
///   - preloadedState: The initial state.
///   - enhancer: An optional store enhancer, such as `applyMiddleware(_:)`.
/// - Throws: Whatever the reducer throws for ``ActionTypes/initialize``, or what an
///   enhancer throws while it builds the store.
public func createStore<State, Action>(
    _ reducer: @escaping Reducer<State, Action>,
    _ preloadedState: State,
    _ enhancer: StoreEnhancer<State, Action>? = nil
) throws -> Store<State, Action> {
    if let enhancer {
        return try enhancer({ reducer, preloadedState in
            try createStore(reducer, preloadedState)
        })(reducer, preloadedState)
    }

    let core = StoreCore(reducer: reducer, state: preloadedState)
    let store = Store(core: core, dispatcher: core.dispatch)
    _ = try store.dispatcher(ActionTypes.initialize)
    return store
}

/// The mutable heart of a store created by ``createStore(_:_:_:)``.
final class StoreCore<State, Action> {
    private var reducer: Reducer<State, Action>
    private(set) var state: State
    private var listeners: [(id: Int, listener: StoreSubscriber)] = []
    private var nextListenerID = 0
    private var isDispatching = false

    init(reducer: @escaping Reducer<State, Action>, state: State) {
        self.reducer = reducer
        self.state = state
    }

    /// Throws ``StoreError/dispatchWhileReducing`` while a reducer is running. Every
    /// public entry into the dispatch chain calls it before any middleware runs.
    func ensureNotReducing() throws {
        guard !isDispatching else { throw StoreError.dispatchWhileReducing }
    }

    /// Swaps the reducer, unless a reducer is running: checked before swapping, so a
    /// refused call leaves the current reducer in place.
    func replaceReducer(_ next: @escaping Reducer<State, Action>) throws {
        try ensureNotReducing()
        reducer = next
    }

    func subscribe(_ listener: @escaping StoreSubscriber) -> StoreSubscription {
        let id = nextListenerID
        nextListenerID += 1
        listeners.append((id, listener))

        var isSubscribed = true
        return { [weak self] in
            guard isSubscribed, let self else { return }
            isSubscribed = false
            self.listeners.removeAll { $0.id == id }
        }
    }

    /// The end of every dispatch chain.
    func dispatch(_ action: Any) throws -> Any {
        guard isPlainAction(action) else { throw StoreError.nonPlainAction }
        // The Kotlin seed left this guard commented out, which lets a reducer's nested
        // dispatch be silently overwritten by the outer reducer's result. The public
        // entries check first, before any middleware; this one covers a dispatcher a
        // middleware or an enhancer kept and called directly.
        try ensureNotReducing()

        // Arrays are values: this is the snapshot later (un)subscriptions cannot touch.
        // It is taken here, at the end of the middleware chain and before the reducer
        // runs: a middleware's (un)subscriptions before `next` count for this action,
        // the reducer's and the listeners' wait for the next dispatch.
        let snapshot = listeners

        if let action = action as? Action {
            isDispatching = true
            defer { isDispatching = false }
            state = try reducer(state, action)
        } else if !(action is ActionTypes) {
            throw StoreError.unexpectedAction
        }

        for entry in snapshot { entry.listener() }
        return action
    }
}
