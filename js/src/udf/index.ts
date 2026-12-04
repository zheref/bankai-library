/**
 * Unidirectional data flow — TypeScript port of BankaiUDF (`redux/*.kt`), which is in
 * turn adapted from ReduxKotlin (MIT; see NOTICE.md).
 *
 * Imported as `@zheref/bankai-core/udf`.
 */

export type Action = unknown;

/** Dispatched once when a store is created, so every reducer returns its initial state. */
export const INIT: unique symbol = Symbol("@@bankai/INIT");
/** Dispatched when a store's reducer is replaced. */
export const REPLACE: unique symbol = Symbol("@@bankai/REPLACE");

/** The actions a store dispatches to its own reducer: `INIT` on creation, `REPLACE` on `replaceReducer`. */
export type InternalAction = typeof INIT | typeof REPLACE;

/** Whether `action` is one of the store's own actions, `INIT` or `REPLACE`. */
export function isInternalAction(action: unknown): action is InternalAction {
  return action === INIT || action === REPLACE;
}

/**
 * Computes the next state. Besides the store's actions `A`, a reducer receives the
 * store's own {@link InternalAction}s (`INIT`, `REPLACE`), so its action parameter is
 * typed `A | InternalAction` and a reducer that doesn't handle them won't compile:
 *
 * ```ts
 * const balance: Reducer<number, { amount: number }> = (state, action) =>
 *   isInternalAction(action) ? state : state + action.amount;
 * ```
 */
export type Reducer<S, A = Action> = (state: S, action: A | InternalAction) => S;
export type Dispatcher<A = Action> = (action: A) => unknown;
export type StoreSubscriber = () => void;
export type StoreSubscription = () => void;

/**
 * A store of state `S` reduced by actions `A`. `D` is the type of its `dispatch`: a
 * bare store's takes `A`; an enhancer may extend it, as {@link applyMiddleware} with
 * {@link createThunkMiddleware} does to accept {@link Thunk}s as well.
 */
export interface Store<S, A = Action, D extends Dispatcher<A> = Dispatcher<A>> {
  getState(): S;
  dispatch: D;
  subscribe(listener: StoreSubscriber): StoreSubscription;
  replaceReducer(next: Reducer<S, A>): void;
  /** The current state: `getState()`. */
  readonly state: S;
}

/** Creates a store whose `dispatch` is `D`. */
export type StoreCreator<S, A = Action, D extends Dispatcher<A> = Dispatcher<A>> = (
  reducer: Reducer<S, A>,
  preloadedState: S,
) => Store<S, A, D>;
/** Wraps a bare store creator; `D` is the dispatch type of the stores it creates. */
export type StoreEnhancer<S, A = Action, D extends Dispatcher<A> = Dispatcher<A>> = (
  create: StoreCreator<S, A>,
) => StoreCreator<S, A, D>;
/**
 * One link in the dispatch chain. `store.dispatch` is the enhanced store's whole
 * dispatch, `D`; `next` passes an action on to the rest of the chain.
 */
export type Middleware<S, A = Action, D extends Dispatcher<A> = Dispatcher<A>> = (
  store: Store<S, A, D>,
) => (next: Dispatcher<A>) => (action: A) => unknown;

/** Whether `action` can be dispatched to a bare store: anything but a function. */
export function isPlainAction(action: unknown): boolean {
  return typeof action !== "function";
}

/**
 * Creates a store holding the state tree. The only way to change state is
 * `dispatch(action)`. Not safe to call from a reducer: `getState`, `subscribe` and
 * unsubscribing throw while a reducer runs.
 */
export function createStore<S, A = Action, D extends Dispatcher<A> = Dispatcher<A>>(
  reducer: Reducer<S, A>,
  preloadedState: S,
  enhancer: StoreEnhancer<S, A, D>,
): Store<S, A, D>;
export function createStore<S, A = Action>(
  reducer: Reducer<S, A>,
  preloadedState: S,
  enhancer?: undefined,
): Store<S, A>;
export function createStore<S, A, D extends Dispatcher<A>>(
  reducer: Reducer<S, A>,
  preloadedState: S,
  enhancer?: StoreEnhancer<S, A, D>,
): Store<S, A> | Store<S, A, D> {
  if (enhancer) {
    return enhancer((r, initial) => createStore(r, initial))(reducer, preloadedState);
  }

  let currentReducer = reducer;
  let currentState = preloadedState;
  let currentListeners: StoreSubscriber[] = [];
  let nextListeners = currentListeners;
  let isDispatching = false;

  const ensureCanMutateNextListeners = (): void => {
    if (nextListeners === currentListeners) nextListeners = [...currentListeners];
  };

  const getState = (): S => {
    if (isDispatching) {
      throw new Error(
        "You may not call store.getState() while the reducer is executing. The reducer has already received the state as an argument.",
      );
    }
    return currentState;
  };

  const subscribe = (listener: StoreSubscriber): StoreSubscription => {
    if (isDispatching) {
      throw new Error("You may not call store.subscribe() while the reducer is executing.");
    }
    let isSubscribed = true;
    ensureCanMutateNextListeners();
    nextListeners.push(listener);
    return () => {
      if (!isSubscribed) return;
      if (isDispatching) {
        throw new Error("You may not unsubscribe from a store listener while the reducer is executing.");
      }
      isSubscribed = false;
      ensureCanMutateNextListeners();
      nextListeners.splice(nextListeners.indexOf(listener), 1);
    };
  };

  const dispatch = (action: A | InternalAction): unknown => {
    if (!isPlainAction(action)) {
      throw new TypeError("Actions must not be functions. Use custom middleware (e.g. a thunk) for async actions.");
    }
    if (isDispatching) {
      // The Kotlin seed left this guard commented out, which lets a reducer's nested
      // dispatch be silently overwritten by the outer reducer's result.
      throw new Error("Reducers may not dispatch actions.");
    }
    try {
      isDispatching = true;
      currentState = currentReducer(currentState, action);
    } finally {
      isDispatching = false;
    }
    currentListeners = nextListeners;
    for (const listener of currentListeners) listener();
    return action;
  };

  const store: Store<S, A> = {
    getState,
    dispatch,
    subscribe,
    replaceReducer(next: Reducer<S, A>): void {
      currentReducer = next;
      dispatch(REPLACE);
    },
    get state(): S {
      return getState();
    },
  };

  dispatch(INIT);
  return store;
}

/**
 * Runs `reducers` in sequence, each receiving the state the previous one returned and
 * the same action, the store's {@link InternalAction}s included.
 * This is BankaiUDF's semantics, not redux.js's keyed `combineReducers`.
 */
export function combineReducers<S, A = Action>(...reducers: Reducer<S, A>[]): Reducer<S, A> {
  return (state, action) => reducers.reduce((s, reducer) => reducer(s, action), state);
}

/** Composes single-argument functions right to left: `compose(f, g)(x)` is `f(g(x))`. */
export function compose<T>(...functions: ((value: T) => T)[]): (value: T) => T {
  return (value) => functions.reduceRight((acc, fn) => fn(acc), value);
}

/**
 * A store enhancer that runs every dispatch through `middlewares`, first to last.
 *
 * Each middleware receives a store whose `dispatch` is a stable forwarding function, as
 * in redux.js: destructuring it (`({ dispatch }) => next => action => …`) is safe, and a
 * dispatch made through it runs the whole chain. Calling it while the middleware is
 * still being constructed throws, because the chain doesn't exist yet.
 */
export function applyMiddleware<S, A = Action, D extends Dispatcher<A> = Dispatcher<A>>(
  ...middlewares: Middleware<S, A, D>[]
): StoreEnhancer<S, A, D>;
/**
 * The thunk middleware alone, from `createThunkMiddleware()` without type arguments:
 * the enhancer fits any store, and `createStore` gives it a {@link ThunkDispatch} for
 * the reducer's state and action types.
 */
export function applyMiddleware(thunk: ThunkMiddleware): ThunkStoreEnhancer;
/** The thunk middleware first, then middleware typed for the store's `S` and `A`. */
export function applyMiddleware<S, A = Action>(
  thunk: ThunkMiddleware,
  ...middlewares: Middleware<S, A, ThunkDispatch<S, A>>[]
): StoreEnhancer<S, A, ThunkDispatch<S, A>>;
export function applyMiddleware<S, A, D extends Dispatcher<A>>(
  ...middlewares: (Middleware<S, A, D> | ThunkMiddleware)[]
): StoreEnhancer<S, A, D> {
  return (create) => (reducer, preloadedState) => {
    const store = create(reducer, preloadedState);
    let dispatch: Dispatcher<A> = () => {
      throw new Error(
        "Dispatching while constructing your middleware is not allowed. Other middleware would not be applied to this dispatch.",
      );
    };
    // The chain accepts whatever its middleware accept; typing that as `D` is the
    // middleware's promise (e.g. the thunk middleware's), not something checkable here.
    const forward = ((action: A) => dispatch(action)) as D;
    const enhanced: Store<S, A, D> = {
      getState: () => store.getState(),
      dispatch: forward,
      subscribe: (listener) => store.subscribe(listener),
      replaceReducer: (next) => store.replaceReducer(next),
      get state(): S {
        return store.getState();
      },
    };
    // A ThunkMiddleware is generic over the store; here it's applied to this one.
    const chain = (middlewares as Middleware<S, A, D>[]).map((middleware) => middleware(enhanced));
    dispatch = compose(...chain)(store.dispatch);
    return enhanced;
  };
}

/** Builds a middleware from one function of `(store, next, action)`. */
export function middleware<S, A = Action, D extends Dispatcher<A> = Dispatcher<A>>(
  handle: (store: Store<S, A, D>, next: Dispatcher<A>, action: A) => unknown,
): Middleware<S, A, D> {
  return (store) => (next) => (action) => handle(store, next, action);
}

/**
 * An async action: a function dispatched to a store with the thunk middleware applied,
 * called with the store's thunk-capable `dispatch` (so it can dispatch nested thunks),
 * `getState` and the middleware's extra argument. Dispatching it returns its result `R`.
 */
export type Thunk<S, A = Action, R = unknown> = (
  dispatch: ThunkDispatch<S, A>,
  getState: () => S,
  extraArgument: unknown,
) => R;

/** The `dispatch` of a store with the thunk middleware: takes a {@link Thunk} or an action `A`. */
export interface ThunkDispatch<S, A = Action> {
  <R>(thunk: Thunk<S, A, R>): R;
  (action: A): unknown;
}

/**
 * The middleware {@link createThunkMiddleware} returns when called without type
 * arguments: it fits a store of any state and action types, which `createStore` infers
 * from the reducer.
 */
export interface ThunkMiddleware {
  <S, A>(store: Store<S, A, ThunkDispatch<S, A>>): (next: Dispatcher<A>) => (action: A) => unknown;
}

/** What `applyMiddleware(createThunkMiddleware())` returns: an enhancer for a store of any `S` and `A`. */
export interface ThunkStoreEnhancer {
  <S, A>(create: StoreCreator<S, A>): StoreCreator<S, A, ThunkDispatch<S, A>>;
}

/**
 * Middleware that calls dispatched functions as {@link Thunk}s and passes everything
 * else on. The store it is applied to gets a {@link ThunkDispatch}; thunks never reach
 * the reducer, whose input type stays `A | InternalAction`.
 *
 * ```ts
 * const store = createStore(reducer, initialState, applyMiddleware(createThunkMiddleware()));
 * store.dispatch((dispatch, getState) => dispatch({ type: "loaded" }));
 * ```
 *
 * Put it first, so later middleware only see plain actions:
 * `applyMiddleware(createThunkMiddleware(), logger)`. Elsewhere in the chain, name the
 * store's types: `createThunkMiddleware<State, AppAction>()`.
 */
export function createThunkMiddleware(extraArgument?: unknown): ThunkMiddleware;
export function createThunkMiddleware<S, A = Action>(
  extraArgument?: unknown,
): Middleware<S, A, ThunkDispatch<S, A>>;
export function createThunkMiddleware(extraArgument?: unknown): ThunkMiddleware {
  return <S, A>(store: Store<S, A, ThunkDispatch<S, A>>) =>
    (next: Dispatcher<A>) =>
    (action: A): unknown => {
      const dispatched: unknown = action;
      if (typeof dispatched === "function") {
        return (dispatched as Thunk<S, A>)(store.dispatch, () => store.getState(), extraArgument);
      }
      return next(action);
    };
}
