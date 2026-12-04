# Changelog — JavaScript / TypeScript package

All notable changes to `@zheref/bankai-core`. Tags are `js/vX.Y.Z`.

## [Unreleased]

### Added

- `@zheref/bankai-core`, a TypeScript port of BankaiCore (Swift, b056f5c) and
  BankaiCore/BankaiUDF (Kotlin, abe302d): repositories and flows, feature flags,
  grouped lists, op stacks, time/date, collection and string helpers, bindings, and the
  `/udf` store (see PROVENANCE.md). Proposed first release: `js/v0.1.0`.
- Timed data, ported from `TimedData.swift`: `secondsCounter`, `countdown` and
  `dateFlow`, as cancellable async iterators on an injectable `TimerScheduler`
  (`systemScheduler` by default), each ending quietly on `return()` or an `AbortSignal`.
- `createFlow`, ported from Kotlin's `createFlow` and Swift's `AnyPublisher.create`:
  turns a callback producer into a lazy async iterator, with a teardown that runs once
  when the flow ends, an optional bounded buffer and an `AbortSignal`.
- The package name is a placeholder until the maintainer rules on it; `"private": true`
  keeps `npm publish` from running under a provisional name.

### Behaviour worth knowing in the first release

- A `RepositoryFlow` body that throws synchronously (a non-async function) ends the flow
  with a `RepoSyncError` failure, as a rejected promise does.
- `createFlow`, `secondsCounter`, `countdown` and `dateFlow` return a
  `CancellableAsyncIterator<T>` (exported as a type), not an `AsyncGenerator`. It has
  `next()`, `return()`, `throw()` and `[Symbol.asyncIterator]`, so `for await` and hand
  driving work as with a generator, but `return()` and `throw()` end the stream at once
  even while a `next()` is pending (a generator's would queue behind it): the pending
  `next()` settles with `{ done: true }`, the teardown runs or the timer is cancelled,
  and `throw(error)` then rejects with `error`. Overlapping `next()` calls settle in
  order. Code that annotated these results as `AsyncGenerator` should use the new type.
- An `AbortSignal` passed to these streams ends them quietly even after the producer
  completed or failed: values still buffered and a queued failure are discarded, and the
  next `next()` settles with `{ done: true }`. The abort listener stays attached until
  nothing is left to deliver or the consumer leaves, and is removed then.
- `secondsCounter` and `countdown` end with their last value: the stream completes as
  the last tick is delivered, so a consumer that reads exactly that many values by hand
  leaves no abort listener or timer behind, without a further `next()`.
- A `createFlow` teardown that throws, and a collector that throws after it already
  ended the flow, are re-thrown asynchronously (reported as uncaught), as a
  `RepositoryFlow` handler that throws is; neither reaches the producer, the abort
  dispatch or the consumer, and the flow ends as it would have.
- Negative durations read as a sign before the absolute value: `digitalDuration(-65)` is
  `"-01:05"` and `readable(-65)` is `"-1 minute"`. A count that rounds to 0 carries no
  sign. The Swift original prints `-1:-5` here; PROVENANCE.md lists the difference.

### Security

- Development only: vitest `3.2.7` → `4.1.12`, which clears the three `npm audit`
  findings that came through it (critical: tinypool prototype pollution,
  GHSA-5gmw-xhrv-c9v3 and GHSA-85c8-ppgw-ccpr; moderate: `@vitest/mocker`,
  GHSA-82fw-gwwq-j7x9 and GHSA-qxg6-89mg-rqv8). vitest 5 was not taken: its `engines`
  drop Node 20. The published package is unaffected; it has no runtime dependencies.
