# Changelog — Apple package

All notable changes to the SwiftPM package (`BankaiCore`, `BankaiApple`, `BankaiUDF`). Tags are bare
semantic versions.

## [Unreleased]

### Added

- `BankaiCore` and `BankaiApple` products, seeded from zheref/BankaiCore@b056f5c and
  zheref/BankaiApple@a69891e (see PROVENANCE.md). Proposed first release: `0.1.0`.
- `BankaiUDF` product: the Redux-style store the Kotlin and TypeScript packages ship
  (`createStore`, `applyMiddleware`, `middleware`, `combineReducers`, `compose`,
  `typedReducer`, `createThunkMiddleware` / `Thunk`), ported from
  `android/BankaiUDF/.../redux/*.kt` with `js/src/udf/index.ts`'s semantics. Misuse throws
  `StoreError`, a reducer may not dispatch, and the store is not `Sendable`.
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
  used to be dropped; they are now buffered and released in order as demand arrives, a
  completion or failure follows the values sent before it, nothing is delivered after a
  cancel, and the collector's `AnyCancellable` is cancelled exactly once, on cancel or
  after the completion. The collector's `send` parameter is now `@escaping`, so a
  collector can send later or from another thread; before, only synchronous sends
  compiled.
