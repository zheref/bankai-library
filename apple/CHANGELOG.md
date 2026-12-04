# Changelog — Apple package

All notable changes to the SwiftPM package (`BankaiCore`, `BankaiApple`, `BankaiUDF`). Tags are bare
semantic versions.

## [Unreleased]

### Added

- `BankaiCore` and `BankaiApple` products, seeded from zheref/BankaiCore@b056f5c and
  zheref/BankaiApple@a69891e (see PROVENANCE.md). Proposed first release: `0.1.0`.
- `BankaiUDF` product, the cross-stack parity primitive: the Redux-style store the Kotlin
  and TypeScript packages ship, ported from `android/BankaiUDF/.../redux/*.kt` with
  `js/src/udf/index.ts`'s semantics. `Store<State, Action>` (typed actions, as in
  TypeScript's `Store<S, A>`) and `AnyStore<State>` for untyped ones; `createStore`,
  `applyMiddleware`, `middleware` with a `MiddlewareAPI`, `combineReducers` (in sequence),
  `compose`, `typedReducer`, `createThunkMiddleware` and `Thunk<State, Action>` with a
  typed `ThunkDispatch`, and `Store(_:wrappingDispatch:)` for custom enhancers. Reading
  state and (un)subscribing never throw and are allowed at any time (listeners are
  snapshotted when an action reaches the reducer, at the end of the middleware chain);
  `dispatch` and `replaceReducer` throw `StoreError` for misuse and refuse to run from a
  reducer, through any entry into the middleware chain and before any middleware or
  thunk runs. The store is not `Sendable`, and the module compiles in the Swift 6
  language mode. The deliberate differences from Kotlin and TypeScript are listed in
  PROVENANCE.md.
- `BankaiCore` parity helpers that the Kotlin and TypeScript packages already had:
  `String.camelCase()`, `String.random(length:)` (with a `using:` generator overload),
  `listMixing(_:...)`, `Array.plusElements(of:)` and `ZBinding` (`init(get:set:)`,
  `.create(_:)`, `.constant(_:)`, `current`).

### Fixed

- `AnyPublisher.create` delivered nothing, not even completion, when its collector sent
  events synchronously: it ran the collector before the subscriber had demand. The
  collector now runs once per subscriber, after that subscriber is attached, and a
  downstream that cancels early still cancels it.
- `AnyPublisher.create` now honours demand. Values beyond the subscriber's current demand
  used to be dropped; they are now buffered and released in order as demand arrives
  (the buffer is unbounded: a collector that outpaces demand grows memory), a
  completion or failure follows the values sent before it, nothing is delivered after a
  cancel (except, for a cancel from another thread, a delivery already under way), and
  the collector's `AnyCancellable` is cancelled exactly once, on cancel or after the
  completion. The collector's `send` parameter is now `@escaping`, so a collector can
  send later or from another thread; before, only synchronous sends compiled. The
  subscription releases the subscriber, buffered and delivered values and a pending
  failure only outside its lock, so their cleanup may send to or cancel the same
  subscription without deadlocking.
