// Adapted from reduxkotlin/redux-kotlin and reduxjs/redux (MIT); see apple/NOTICE.md.
//
//  Store.swift
//  BankaiUDF
//
//  Swift port of BankaiUDF's `createStore` (android/BankaiUDF/.../redux/CreateStore.kt,
//  js/src/udf/index.ts).
//

/// Holds a state tree. The only way to change it is ``dispatch(_:)``.
///
/// ## Concurrency
///
/// A store is **not thread-safe and not `Sendable`**, like the Kotlin `createStore`: it
/// belongs to the isolation domain that created it (typically the main actor, or one
/// actor of yours) and must only be used from there. The compiler enforces this in the
/// Swift 6 language mode, because the store cannot cross an isolation boundary. Work
/// that finishes elsewhere, such as a `Task` started by a thunk, has to hop back to the
/// store's isolation before it dispatches.
///
/// Misuse (reading, subscribing or dispatching while a reducer runs) throws a
/// ``StoreError`` instead of trapping.
public final class Store<State> {

    /// The dispatch function behind ``dispatch(_:)``. Store enhancers replace it to wrap
    /// every dispatch, as `applyMiddleware(_:)` does.
    public var dispatcher: Dispatcher

    private let readState: () throws -> State
    private let addSubscriber: (@escaping StoreSubscriber) throws -> StoreSubscription
    let swapReducer: (@escaping Reducer<State>) throws -> Void

    /// Creates a store from its four operations. ``createStore(_:_:_:)`` is the usual way
    /// to get one; this initializer lets a custom enhancer decorate an existing store.
    /// - Parameter replaceReducer: Swaps the reducer only, or throws without swapping
    ///   (for instance while a reducer runs). ``replaceReducer(_:)`` then dispatches
    ///   ``ActionTypes/replace`` through ``dispatcher``.
    public init(
        getState: @escaping () throws -> State,
        dispatch: @escaping Dispatcher,
        subscribe: @escaping (@escaping StoreSubscriber) throws -> StoreSubscription,
        replaceReducer: @escaping (@escaping Reducer<State>) throws -> Void
    ) {
        self.readState = getState
        self.dispatcher = dispatch
        self.addSubscriber = subscribe
        self.swapReducer = replaceReducer
    }

    /// Reads the state tree.
    /// - Throws: ``StoreError/getStateWhileReducing`` when called from a reducer.
    public func getState() throws -> State {
        try readState()
    }

    /// The current state: ``getState()``.
    public var state: State {
        get throws { try readState() }
    }

    /// Dispatches an action through ``dispatcher``.
    /// - Returns: The action for a bare store, or what the middleware chain returns.
    /// - Throws: ``StoreError/dispatchWhileReducing`` when called from a reducer,
    ///   ``StoreError/nonPlainAction`` for a ``Thunk`` no middleware handled, and anything
    ///   the reducer or a middleware throws.
    @discardableResult
    public func dispatch(_ action: Any) throws -> Any {
        try dispatcher(action)
    }

    /// Adds a change listener, called after every dispatch.
    ///
    /// Listeners are snapshotted at the start of each notification: subscribing or
    /// unsubscribing from a listener takes effect from the next dispatch.
    /// - Returns: A function that removes the listener; calling it twice is a no-op.
    /// - Throws: ``StoreError/subscribeWhileReducing`` when called from a reducer.
    @discardableResult
    public func subscribe(_ listener: @escaping StoreSubscriber) throws -> StoreSubscription {
        try addSubscriber(listener)
    }

    /// Replaces the reducer and dispatches ``ActionTypes/replace`` through ``dispatcher``.
    /// - Throws: ``StoreError/dispatchWhileReducing`` when called from a reducer, before
    ///   anything is swapped, and anything the reducer or a middleware throws for
    ///   ``ActionTypes/replace``.
    public func replaceReducer(_ next: @escaping Reducer<State>) throws {
        try swapReducer(next)
        try dispatch(ActionTypes.replace)
    }

    /// A store that forwards to this one without retaining it. Middleware receive this
    /// view, so a store does not keep itself alive through its own middleware chain.
    func weaklyForwarding() -> Store<State> {
        Store(
            getState: { [weak self] in
                guard let self else { throw StoreError.storeReleased }
                return try self.getState()
            },
            dispatch: { [weak self] action in
                guard let self else { throw StoreError.storeReleased }
                return try self.dispatch(action)
            },
            subscribe: { [weak self] listener in
                guard let self else { throw StoreError.storeReleased }
                return try self.subscribe(listener)
            },
            replaceReducer: { [weak self] next in
                guard let self else { throw StoreError.storeReleased }
                try self.swapReducer(next)
            }
        )
    }
}

/// A store is confined to the isolation domain that created it; see ``Store``.
@available(*, unavailable)
extension Store: Sendable {}

/// Creates a store holding the state tree, then dispatches ``ActionTypes/initialize``.
///
/// - Parameters:
///   - reducer: Returns the next state given the current one and an action.
///   - preloadedState: The initial state.
///   - enhancer: An optional store enhancer, such as `applyMiddleware(_:)`.
/// - Throws: Whatever the reducer throws for ``ActionTypes/initialize``, or what an
///   enhancer throws while it builds the store.
public func createStore<State>(
    _ reducer: @escaping Reducer<State>,
    _ preloadedState: State,
    _ enhancer: StoreEnhancer<State>? = nil
) throws -> Store<State> {
    if let enhancer {
        return try enhancer({ reducer, preloadedState in
            try createStore(reducer, preloadedState)
        })(reducer, preloadedState)
    }

    let core = StoreCore(reducer: reducer, state: preloadedState)
    let store = Store(
        getState: core.getState,
        dispatch: core.dispatch,
        subscribe: core.subscribe,
        replaceReducer: core.replaceReducer
    )
    try store.dispatch(ActionTypes.initialize)
    return store
}

/// The mutable heart of a store created by ``createStore(_:_:_:)``.
private final class StoreCore<State> {
    private var reducer: Reducer<State>
    private var state: State
    private var listeners: [(id: Int, listener: StoreSubscriber)] = []
    private var nextListenerID = 0
    private var isDispatching = false

    init(reducer: @escaping Reducer<State>, state: State) {
        self.reducer = reducer
        self.state = state
    }

    /// Swaps the reducer, unless a reducer is running: checked before swapping, so a
    /// refused call leaves the current reducer in place.
    func replaceReducer(_ next: @escaping Reducer<State>) throws {
        guard !isDispatching else { throw StoreError.dispatchWhileReducing }
        reducer = next
    }

    func getState() throws -> State {
        guard !isDispatching else { throw StoreError.getStateWhileReducing }
        return state
    }

    func subscribe(_ listener: @escaping StoreSubscriber) throws -> StoreSubscription {
        guard !isDispatching else { throw StoreError.subscribeWhileReducing }
        let id = nextListenerID
        nextListenerID += 1
        listeners.append((id, listener))

        var isSubscribed = true
        return { [weak self] in
            guard isSubscribed, let self else { return }
            guard !self.isDispatching else { throw StoreError.unsubscribeWhileReducing }
            isSubscribed = false
            self.listeners.removeAll { $0.id == id }
        }
    }

    func dispatch(_ action: Any) throws -> Any {
        guard isPlainAction(action) else { throw StoreError.nonPlainAction }
        // The Kotlin seed left this guard commented out, which lets a reducer's nested
        // dispatch be silently overwritten by the outer reducer's result.
        guard !isDispatching else { throw StoreError.dispatchWhileReducing }

        do {
            isDispatching = true
            defer { isDispatching = false }
            state = try reducer(state, action)
        }

        // Arrays are values: this is the snapshot later (un)subscriptions cannot touch.
        let snapshot = listeners
        for entry in snapshot { entry.listener() }
        return action
    }
}
