# Changelog — JavaScript / TypeScript package

All notable changes to `@zheref/bankai-core`. Tags are `js/vX.Y.Z`.

## [Unreleased]

### Added

- `@zheref/bankai-core`, a TypeScript port of BankaiCore (Swift, b056f5c) and
  BankaiCore/BankaiUDF (Kotlin, abe302d): repositories and flows, feature flags,
  grouped lists, op stacks, time/date, collection and string helpers, bindings, and the
  `/udf` store (see PROVENANCE.md). Proposed first release: `js/v0.1.0`.
- The package name is a placeholder until the maintainer rules on it; `"private": true`
  keeps `npm publish` from running under a provisional name.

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
