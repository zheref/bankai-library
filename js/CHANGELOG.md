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
