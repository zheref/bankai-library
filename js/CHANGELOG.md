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

### Fixed

- A `RepositoryFlow` body that throws synchronously (a non-async function) now ends
  the flow with a `RepoSyncError` failure, as a rejected promise does, instead of
  escaping as an uncaught exception and leaving the consumer waiting.
- Negative durations read as a sign before the absolute value: `digitalDuration(-65)`
  is `"-01:05"` (was `"-1:-5"`) and `readable(-65)` is `"-1 minute"` (was
  `"-65 seconds"`). A count that rounds to 0 carries no sign.
