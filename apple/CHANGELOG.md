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
