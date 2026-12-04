# Provenance — JavaScript / TypeScript package (npm)

Seeded on 2026-11-22 for [zheref/hatsu#618](https://github.com/zheref/hatsu/issues/618).

## Why this is a port, not a copy

The epic's plan notes named an archived repository as this package's seed. The
maintainer ruled otherwise on 2026-11-22: that repository is the **legacy version of
Hatsu/Nen** (process machinery and handbooks), not a component library, and must not be
touched. It holds no reusable TypeScript library to copy anyway. Nothing in this package
comes from it.

Per the same ruling, the JS package is a **TypeScript port of the existing Bankai
libraries**, so every supported stack has a version of the same primitives:

| Module | Ported from | Commit |
| --- | --- | --- |
| `featureFlags.ts` | zheref/BankaiCore `FeatureFlags.swift` | `b056f5c` |
| `listGroup.ts` | zheref/BankaiCore `ListGroup.swift`, `Printable.swift` | `b056f5c` |
| `opStack.ts` | zheref/BankaiCore `OpStack.swift` | `b056f5c` |
| `repository.ts` | zheref/BankaiCore `Repository.swift`, `Repository+Core.swift`, `ARepositoryOf.swift`, `RepositoryFlow.swift` | `b056f5c` |
| `time.ts` | zheref/BankaiCore `StandardExtensions.swift`, `Date+Extensions.swift`; zheref/BankaiAndroid `parity/Date+Extensions.kt` | `b056f5c`, `abe302d` |
| `collections.ts` | zheref/BankaiCore `Collections+Extensions.swift`; zheref/BankaiAndroid `utils/Collections.kt` | `b056f5c`, `abe302d` |
| `strings.ts` | zheref/BankaiAndroid `utils/Strings.kt`; BankaiCore `String.randomUUID` | `abe302d`, `b056f5c` |
| `binding.ts` | zheref/BankaiAndroid `parity/Standard.kt` (`ZBinding`) | `abe302d` |
| `timedData.ts` | zheref/BankaiCore `TimedData.swift` (`Int`/`TimeInterval.secondsCounter`, `TimeInterval.countdown`, `Date.flow`); zheref/Bankai `Kotlin/BankaiReactive/primitives/IntExtensions.kt` (`Int.secondsCounter`) | `b056f5c`, `c8ee02b` |
| `flow.ts` | zheref/BankaiAndroid `BankaiUDF/src/main/kotlin/rx/Convenience.kt` (`createFlow`, `ZEvent`); zheref/BankaiCore `TimedData.swift` (`AnyPublisher.create`) | `abe302d`, `b056f5c` |
| `udf/index.ts` | zheref/BankaiAndroid `BankaiUDF/src/main/kotlin/redux/*.kt` (adapted from ReduxKotlin, MIT; see [NOTICE.md](NOTICE.md)) | `abe302d` |

The tests port the seeds' own suites where they exist (`StandardExtensionsTests.swift`,
`DateExtensionsTests.swift`, `RepositoryTests.swift`, `RepositoryFlowTests.swift`,
`StringsTests.kt`, `CollectionTests.kt`) and add coverage for the rest.

## Deliberate differences from the seeds

Idiomatic TypeScript, with behaviour matching on every case the seeds test. Where a seed
had a defect, the port fixes it rather than copy it:

- **Durations are seconds** (`Duration.minutes(10)` → `600`), like `TimeInterval`.
  `readable()` agrees with the Swift test table. Two fixes: plurals use `count !== 1`
  (Swift used `> 1`, giving `"0 second"`), and the abbreviated minute/second labels are
  `min`/`sec` (Swift had the plural and singular abbreviations swapped).
- **`Repository.save(items, attemptPush)` honours `attemptPush`.** The Swift version
  ignored the flag and always pushed.
- **`Repository.fetch` control flow** (Swift `Repository+Core.swift`):
  - `filter.onlyLocally` now skips the remotes. Swift still pulled them after completing.
  - A repository with no remotes completes after the local snapshot even when
    `onlyLocally: false` is passed. Swift's flow never completed in that case.
  - A failed local retrieve stops the fetch. Swift went on to pull the remotes into a
    flow that had already failed.
  - The first failing remote stops the remaining remotes. Swift's loop kept pulling.
  - The array the local source returns is copied before remotes are merged into it, so
    a source that hands back its own backing array is never mutated. Swift arrays copy
    on assignment, so the seed never had this problem; the port must copy explicitly.
- **`RepositoryFlow`** keeps the `onLocal` / `onRemote` / `onFailure` / `onCompletion`
  + `run()` shape. Combine's `republish()` becomes `snapshots()`, an async iterator.
  Unlike `republish()`'s unbounded buffer, a flow has **one consumer** and runs once:
  a second `run()` or `snapshots()` throws instead of hanging or replaying. Debug
  `print` calls weren't carried over. An exception escaping the body becomes a
  `RepoSyncError` failure instead of being dropped, and a body that returns without
  completing the flow completes it. An exception thrown by a consumer's handler is
  re-thrown as uncaught, never reported as a repository failure.
- **`readable()` bucket edges** use a 30-day month and a 365-day year, so it never
  reads "0 months" (28–29 days) or "0 years" (360–364 days). The Swift seed did.
- **Negative durations** put one `-` before the reading of the absolute value:
  `digitalDuration(-65)` → `"-01:05"`, `readable(-65)` → `"-1 minute"`, counts rounded
  toward zero, and no sign when the count is 0. The Swift seed signs each field
  (`digitalDuration` gives `"-1:-5"`), reads every negative `readable` in seconds with
  a singular label (`self < 60` is always true), and traps on `readable(preferring:)`
  when converting a negative count to `UInt64`.
- **`OpStack`** no longer prints to the console.
- **UDF store:** unsubscribing twice is a no-op (the Kotlin version fell through to
  `removeAt(-1)`). A reducer that dispatches now throws `Reducers may not dispatch
  actions.`, as redux.js and ReduxKotlin do. The Kotlin seed had that guard commented
  out, and the nested dispatch's state was silently lost. The store `applyMiddleware`
  hands to middleware has a stable forwarding `dispatch`, as in redux.js; the Kotlin
  seed passed the store whose `dispatch` it was about to overwrite, so a middleware that
  captured `dispatch` while being constructed kept the throwing placeholder for good.
  Reducers are typed `(state: S, action: A | InternalAction) => S`, where
  `InternalAction` is `typeof INIT | typeof REPLACE` and `isInternalAction` narrows it
  away, so a reducer that doesn't handle the store's own actions fails to compile
  instead of reducing `INIT` to, say, `NaN`. redux.js's `Reducer<S, A>` leaves its
  `INIT` and `REPLACE` actions out of `A` although every reducer receives them at
  runtime; the Kotlin seed's `Reducer<State>` takes `Any` actions, so its type promises
  nothing either way. A store's `dispatch` type follows its enhancer: with the thunk
  middleware it is a `ThunkDispatch` that takes actions and thunks (nested ones
  included), like redux-thunk's `ThunkDispatch`, while reducers still see only actions.
  The Kotlin seed's `Dispatcher` takes `Any`. `combineReducers` keeps BankaiUDF's *sequential* semantics, not
  redux.js's keyed ones. The JVM-only pieces have no JS counterpart and weren't ported:
  `createSameThreadEnforcedStore`, thread utilities, the Combine schedulers and the
  deprecated aliases. (`createFlow` was on this list as coroutine-only; it is now
  ported, below.)

- **Timed data** (`timedData.ts`): Combine publishers become lazy, single-use async
  iterators (`CancellableAsyncIterator`); the Swift `RunLoop` parameter becomes an
  injectable `TimerScheduler` (`now` + `schedule`) plus an `AbortSignal`. The signal,
  the consumer's `return()` and its `throw()` each end the stream quietly and cancel the
  armed timer at once, as cancelling a Combine subscription does. The signal is typed
  structurally (`AbortSignalLike`), and the timers go through `runtime.ts`, so the build
  still needs neither the DOM lib nor `@types/node`. Timing follows Swift, not Kotlin:
  the first value arrives one second in and the stream ends on the last value (Kotlin's
  `secondsCounter` emits `1` at once and waits a further second before completing).
  Ticks keep Foundation `Timer`'s fixed grid and skip the grid points a slow consumer
  missed, so nothing is buffered. Swift's `Int` and `TimeInterval` counters merge into
  one `secondsCounter(seconds, { continuingFrom })` (Swift's `contiuingFrom` typo is not
  carried over), and `Date.flow` is `dateFlow()`. A negative or non-finite duration
  throws a `RangeError` where Swift's `prefix` would trap (negative) or `Int(_:)` would
  crash (non-finite).
- **`createFlow`** (`flow.ts`): the first port skipped it as a coroutine-only piece, but
  what it does — turn a callback producer into a stream with a teardown — is exactly
  what an event listener, socket or callback API needs to become an async iterator, and
  the platform has no portable built-in for it (`events.on` is Node-only). So it is
  ported as a lazy, single-use async iterator, and `ZEvent` becomes `FlowEvent` (`value`
  / `complete` / `failure`). Differences: the buffer is unbounded by default (Kotlin's
  `callbackFlow` holds 64 and `trySend` silently drops past that; the bound is opt-in
  here through `bufferSize`, with the same drop-newest overflow), and `send` returns
  whether the event was accepted. As in Kotlin's `awaitClose`, the teardown runs once
  whenever the flow ends — completion, failure, consumer exit (`break`, `return()` or
  `throw()`, which take effect even while a `next()` waits) or abort — where Swift's
  `create` cancels only on a cancelled subscription. A collector that throws before the
  flow ended fails the flow; one that throws after it already sent `complete` or
  `failure` leaves that ending as delivered, and its error is re-thrown asynchronously
  (reported as uncaught). A teardown that throws is reported the same way, never into
  the producer's `send`, the abort dispatch or the consumer's `return()`, and the flow
  still ends. This follows `RepositoryFlow`'s rule for a handler that throws. The
  collector is synchronous (Kotlin's is `suspend`); an async producer starts its work
  inside it.

No employer or client code or data is in this package.
