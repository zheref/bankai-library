import { describe, expect, it } from "vitest";
import {
  INIT,
  REPLACE,
  type InternalAction,
  type Middleware,
  type Reducer,
  type Thunk,
  applyMiddleware,
  combineReducers,
  compose,
  createStore,
  createThunkMiddleware,
  isInternalAction,
  middleware,
} from "../src/udf/index.js";

type Counter = { count: number; log: string[] };
type CounterAction = { type: "inc"; by: number } | { type: "reset" };

const counter: Reducer<Counter, CounterAction> = (state, action) => {
  if (isInternalAction(action)) return { ...state, log: [...state.log, action.description ?? ""] };
  switch (action.type) {
    case "inc":
      return { ...state, count: state.count + action.by };
    case "reset":
      return { ...state, count: 0 };
  }
};

describe("createStore", () => {
  it("dispatches INIT on creation and reduces actions", () => {
    const store = createStore(counter, { count: 0, log: [] });
    expect(store.state.log).toEqual(["@@bankai/INIT"]);
    store.dispatch({ type: "inc", by: 2 });
    expect(store.getState().count).toBe(2);
  });

  it("notifies subscribers and stops after unsubscribing (twice is a no-op)", () => {
    const store = createStore(counter, { count: 0, log: [] });
    let calls = 0;
    const unsubscribe = store.subscribe(() => calls++);
    store.dispatch({ type: "inc", by: 1 });
    unsubscribe();
    unsubscribe();
    store.dispatch({ type: "inc", by: 1 });
    expect(calls).toBe(1);
  });

  it("refuses getState from inside a reducer and functions as actions", () => {
    let store: ReturnType<typeof createStore<number, unknown>> | undefined;
    store = createStore<number, unknown>((state, action) => {
      if (action === "peek") store?.getState();
      return state;
    }, 0);
    expect(() => store?.dispatch("peek")).toThrow(/getState/);
    expect(() => store?.dispatch(() => {})).toThrow(TypeError);
  });

  it("refuses a dispatch from inside a reducer instead of losing state", () => {
    let store: ReturnType<typeof createStore<number, unknown>> | undefined;
    store = createStore<number, unknown>((state, action) => {
      if (action === "outer") store?.dispatch("inner");
      return action === "inner" ? state + 100 : state + 1;
    }, 0);
    const before = store.state;
    expect(() => store?.dispatch("outer")).toThrow(/Reducers may not dispatch/);
    expect(store.state).toBe(before);
  });

  it("dispatches REPLACE when the reducer is replaced", () => {
    const store = createStore(counter, { count: 0, log: [] });
    store.replaceReducer(counter);
    expect(store.state.log).toEqual(["@@bankai/INIT", "@@bankai/REPLACE"]);
  });
});

describe("internal actions", () => {
  type Deposit = { amount: number };

  it("are part of every reducer's input type, so a reducer must handle them", () => {
    // @ts-expect-error -- `a` may be INIT or REPLACE, which have no `amount`.
    const careless: Reducer<number, Deposit> = (s, a) => s + a.amount;
    // @ts-expect-error -- a reducer that only accepts `Deposit` can't be a store's reducer.
    const rejected = () => createStore((s: number, a: Deposit) => s + a.amount, 0);
    const internal: InternalAction[] = [INIT, REPLACE];
    expect([careless, rejected, internal]).toHaveLength(3);
  });

  it("reach the reducer on creation and on replacement, and the guard recognises them", () => {
    const received: unknown[] = [];
    const balance: Reducer<number, Deposit> = (s, a) => {
      received.push(a);
      return isInternalAction(a) ? s : s + a.amount;
    };
    const store = createStore(balance, 10);
    store.dispatch({ amount: 5 });
    store.replaceReducer(balance);
    expect(store.state).toBe(15);
    expect(received).toEqual([INIT, { amount: 5 }, REPLACE]);
    expect([INIT, REPLACE, Symbol("@@bankai/INIT"), "INIT", { amount: 1 }, undefined].map(isInternalAction)).toEqual([
      true,
      true,
      false,
      false,
      false,
      false,
    ]);
  });

  it("are passed to every reducer combineReducers runs", () => {
    const seen: unknown[] = [];
    const first: Reducer<number, Deposit> = (s, a) => (seen.push(a), isInternalAction(a) ? s : s + a.amount);
    const second: Reducer<number, Deposit> = (s, a) => (seen.push(a), isInternalAction(a) ? s : s * 2);
    const store = createStore(combineReducers(first, second), 1);
    store.dispatch({ amount: 1 });
    expect(store.state).toBe(4);
    expect(seen).toEqual([INIT, INIT, { amount: 1 }, { amount: 1 }]);
  });
});

describe("combineReducers / compose", () => {
  it("runs reducers in sequence (BankaiUDF semantics)", () => {
    const double: Reducer<number> = (s) => s * 2;
    const addOne: Reducer<number> = (s) => s + 1;
    expect(combineReducers(double, addOne)(3, {})).toBe(7);
  });

  it("composes right to left", () => {
    expect(compose<number>((x) => x * 2, (x) => x + 1)(3)).toBe(8);
  });
});

describe("applyMiddleware and thunks", () => {
  it("runs middleware in order and lets thunks dispatch", () => {
    const seen: string[] = [];
    const logger = middleware<Counter, CounterAction>((_store, next, action) => {
      if (typeof action === "object") seen.push(action.type);
      return next(action);
    });
    const store = createStore(
      counter,
      { count: 0, log: [] },
      applyMiddleware(createThunkMiddleware<Counter, CounterAction>("extra"), logger),
    );
    let extra: unknown;
    const thunk: Thunk<Counter, CounterAction> = (dispatch, getState, argument) => {
      extra = argument;
      dispatch({ type: "inc", by: getState().count + 5 });
      return "done";
    };
    expect(store.dispatch(thunk as unknown as CounterAction)).toBe("done");
    expect(extra).toBe("extra");
    expect(store.state.count).toBe(5);
    expect(seen).toEqual(["inc"]);
  });

  it("hands middleware a stable dispatch it can destructure and redispatch through", () => {
    const echo: Middleware<Counter, CounterAction> =
      ({ dispatch }) =>
      (next) =>
      (action) => {
        const result = next(action);
        if (typeof action === "object" && action.type === "inc" && action.by === 1) {
          dispatch({ type: "inc", by: 10 });
        }
        return result;
      };
    const seen: number[] = [];
    const logger = middleware<Counter, CounterAction>((_store, next, action) => {
      if (typeof action === "object" && action.type === "inc") seen.push(action.by);
      return next(action);
    });
    const store = createStore(counter, { count: 0, log: [] }, applyMiddleware(logger, echo));
    store.dispatch({ type: "inc", by: 1 });
    expect(store.state.count).toBe(11);
    expect(seen).toEqual([1, 10]);
  });

  it("keeps the store's own INIT and REPLACE out of the middleware chain", () => {
    const seen: unknown[] = [];
    const spy = middleware<Counter, CounterAction>((_store, next, action) => {
      seen.push(action);
      return next(action);
    });
    const store = createStore(counter, { count: 0, log: [] }, applyMiddleware(spy));
    store.replaceReducer(counter);
    expect(store.state.log).toEqual(["@@bankai/INIT", "@@bankai/REPLACE"]);
    expect(seen).toEqual([]);
  });

  it("refuses dispatch while middleware is being constructed", () => {
    const eager = middleware<number>((_s, next, a) => next(a));
    const constructing = (store: { dispatch: (a: unknown) => unknown }) => {
      store.dispatch("too early");
      return eager(store as never);
    };
    expect(() => createStore<number>((s) => s, 0, applyMiddleware(constructing as never))).toThrow(
      /constructing your middleware/,
    );
  });
});
