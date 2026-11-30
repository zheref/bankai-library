# Changelog — JavaScript / TypeScript package

All notable changes to `@zheref/bankai-core`. Tags are `js/vX.Y.Z`.

## [Unreleased]

### Added

- `@zheref/bankai-core`, a TypeScript port of BankaiCore (Swift, b056f5c) and
  BankaiCore/BankaiUDF (Kotlin, abe302d): repositories and flows, feature flags,
  grouped lists, op stacks, time/date, collection and string helpers, bindings, and the
  `/udf` store (see PROVENANCE.md). Proposed first release: `js/v0.1.0`.
- Timed data, ported from `TimedData.swift`: `secondsCounter`, `countdown` and
  `dateFlow`, as cancellable async generators on an injectable `TimerScheduler`
  (`systemScheduler` by default), each ending quietly on an `AbortSignal`.
- `createFlow`, ported from Kotlin's `createFlow` and Swift's `AnyPublisher.create`:
  turns a callback producer into a lazy async generator, with a teardown that runs once
  when the flow ends, an optional bounded buffer and an `AbortSignal`.
- The package name is a placeholder until the maintainer rules on it; `"private": true`
  keeps `npm publish` from running under a provisional name.

### Behaviour worth knowing in the first release

- A `RepositoryFlow` body that throws synchronously (a non-async function) ends the flow
  with a `RepoSyncError` failure, as a rejected promise does.
- Negative durations read as a sign before the absolute value: `digitalDuration(-65)` is
  `"-01:05"` and `readable(-65)` is `"-1 minute"`. A count that rounds to 0 carries no
  sign. The Swift original prints `-1:-5` here; PROVENANCE.md lists the difference.

### Security

- Development only: vitest `3.2.7` → `4.1.12`, which clears the three `npm audit`
  findings that came through it (critical: tinypool prototype pollution,
  GHSA-5gmw-xhrv-c9v3 and GHSA-85c8-ppgw-ccpr; moderate: `@vitest/mocker`,
  GHSA-82fw-gwwq-j7x9 and GHSA-qxg6-89mg-rqv8). vitest 5 was not taken: its `engines`
  drop Node 20. The published package is unaffected; it has no runtime dependencies.
