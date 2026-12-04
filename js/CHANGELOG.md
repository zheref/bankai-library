# Changelog — JavaScript / TypeScript package

All notable changes to the JavaScript / TypeScript package (its published name is still
open). Tags are `js/vX.Y.Z`.

## [Unreleased]

### Added

- The package, a TypeScript port of BankaiCore (Swift, b056f5c) and
  BankaiCore/BankaiUDF (Kotlin, abe302d): repositories and flows, feature flags,
  grouped lists, op stacks, time/date, collection and string helpers, bindings, and the
  `/udf` store (see PROVENANCE.md). Proposed first release: `js/v0.1.0`.
- The published name is open until the maintainer rules on it: `package.json` carries the
  generic placeholder `package-name-pending`, and `"private": true` keeps `npm publish`
  from running under it.

### Behaviour worth knowing in the first release

- A `RepositoryFlow` body that throws synchronously (a non-async function) ends the flow
  with a `RepoSyncError` failure, as a rejected promise does.
- Negative durations read as a sign before the absolute value: `digitalDuration(-65)` is
  `"-01:05"` and `readable(-65)` is `"-1 minute"`. A count that rounds to 0 carries no
  sign. The Swift original prints `-1:-5` here; PROVENANCE.md lists the difference.
- `ListGroup.removeAt` throws a `RangeError` and leaves the group untouched for any index
  that isn't an in-bounds integer, `NaN` and fractions included (`splice` would otherwise
  truncate `0.5` or `NaN` to `0` and remove the first element).
- `applyMiddleware` hands each middleware a store whose `dispatch` is a stable
  forwarding function, as redux.js does, so a middleware written
  `({ dispatch }) => next => action => …` can redispatch through the whole chain once
  the store exists. Calling it while middleware is being constructed still throws. The
  enhanced store is a new object; the store's own `INIT` and `REPLACE` go straight to
  the reducer and never pass through middleware.
- A reducer's action parameter includes the store's own actions:
  `Reducer<S, A>` is `(state: S, action: A | InternalAction) => S`, with the new
  `InternalAction` type (`typeof INIT | typeof REPLACE`) and `isInternalAction` guard.
  A reducer that doesn't handle `INIT` and `REPLACE` no longer compiles.
- A store with the thunk middleware is typed to take thunks. `Store`, `StoreCreator`,
  `StoreEnhancer`, `Middleware` and `middleware` gain a third type parameter
  `D extends Dispatcher<A> = Dispatcher<A>`, the store's `dispatch` type, and
  `createStore` returns `Store<S, A, D>` for an enhancer's `D`. The new
  `ThunkDispatch<S, A>` takes an action `A` or a `Thunk` and returns the thunk's result;
  `Thunk<S, A, R = unknown>` gains its result type and receives a `ThunkDispatch`, so it
  can dispatch nested thunks. `createThunkMiddleware()` without type arguments returns
  the new `ThunkMiddleware`, which fits any store, and `applyMiddleware` with it first
  returns a store creator whose `dispatch` is a `ThunkDispatch` (alone: the new
  `ThunkStoreEnhancer`). `createThunkMiddleware<S, A>()` returns
  `Middleware<S, A, ThunkDispatch<S, A>>`. A value that is neither an action nor a thunk
  is still a compile error, and a store without the thunk middleware still rejects
  thunks.
