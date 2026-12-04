# Provenance — Android / JVM package (Gradle)

Seeded on 2026-11-22 for [zheref/hatsu#618](https://github.com/zheref/hatsu/issues/618).

| Module | Seed source | Commit | Notes |
| --- | --- | --- | --- |
| `BankaiCore` | [zheref/BankaiAndroid](https://github.com/zheref/BankaiAndroid) `BankaiCore/src` | `abe302d` (2026-08-09) | Sources and tests copied, then adapted: one bug fix (below). |
| `BankaiUDF` | [zheref/BankaiAndroid](https://github.com/zheref/BankaiAndroid) `BankaiUDF/src` | `abe302d` (2026-08-09) | Sources and tests copied, then adapted: package references repointed from upstream `org.reduxkotlin` to `io.zheref.bankai.udf.redux`, and six bug fixes (below). The Redux core is adapted MIT code; see [NOTICE.md](NOTICE.md). |

zheref/BankaiAndroid is the flattened, Android-only extraction of the polyglot
[zheref/Bankai](https://github.com/zheref/Bankai) monorepo (`Kotlin/BankaiCore`,
`Kotlin/BankaiUDF`), and it's what the maintained Android consumer uses today as its `bankai/` git
submodule. That makes it the seed. The monorepo's other Kotlin modules (`BankaiReactive`
and the Compose `BankaiAndroid` library with its sample app) were not part of this
package's scope and stay in zheref/Bankai.

## What changed in the move

- **One Gradle build, two artifacts.** The seed's two standalone builds (each with its own
  wrapper, joined by `includeBuild("../BankaiCore")`) became one multi-project build under
  `android/`, with `:BankaiCore` and `:BankaiUDF`.
- **Coordinates kept:** `io.zheref.bankai.core:BankaiCore` and
  `io.zheref.bankai.udf:BankaiUDF`. Only the version changes, from `1.0-SNAPSHOT` to a
  released `bankaiVersion` (see `gradle.properties`).
- **`BankaiUDF` → `BankaiCore` is now a real dependency.** The seed had it `compileOnly`,
  which left BankaiCore off a consumer's runtime classpath even though
  `createStore` calls it (`isPlainObject`). The published POM now
  declares it.
- **Gradle wrapper regenerated, not copied.** The seed's `gradle-wrapper.jar` didn't match
  the published checksum for its declared Gradle 8.4, so it was dropped. The wrapper was
  regenerated with Gradle 9.5.1 (the version the maintained Android consumer builds with) from the official
  distribution, sha256-verified. `distributionSha256Sum` pins it, and CI validates the jar.
- The foojay toolchain resolver moved from 0.5.0 to 1.0.0 (that consumer's version), since
  0.5.0 predates Gradle 9.
- Unchanged: Kotlin 2.3.20, `jvmToolchain(17)`, kotlinx-datetime 0.7.1, and the
  `-opt-in=kotlin.time.ExperimentalTime` flag on BankaiCore.
- **kotlinx-coroutines moved from 1.6.4 (2022) to 1.10.2**, the latest 1.10 patch, for
  both `-core` and `-test`. The seed pinned 1.6.4 in each module; the version is now
  declared once, as `coroutinesVersion` in `gradle.properties`, beside `bankaiVersion`.
  Every existing test passes unchanged on 1.10.2.
- **Public-API dependencies are `api`.** The seed had them `implementation`:
  `kotlinx-datetime` in BankaiCore and `kotlinx-coroutines-core` in BankaiUDF. Their
  types appear in public signatures (`asLocalTime(): LocalTime`, `createFlow(…): Flow<T>`),
  so as `runtime`-scope POM dependencies a consumer couldn't compile calls to them. The
  `includeBuild` setup had hidden that.
- **Strict explicit-API mode** (`explicitApi()`) for both modules. The seed's implicitly
  public declarations (`listMixing`, `plusElementsOf`, `ZBinding`, `ZFlowOf`, BankaiUDF's
  `main()`, and the `Int.minutes`-style and `aDayOut` properties' inferred types) were
  made explicit as they were: nothing was narrowed, so the public surface is the seed's.
  The binary-compatibility validator is deliberately not added yet; it comes with the
  release that cuts the first tag, when there is a baseline to check against.
- Added `maven-publish` with sources and javadoc jars and POM metadata (description,
  MIT, SCM). Every published jar carries the repository `LICENSE` and this package's
  `NOTICE.md` in `META-INF/`. Remote publishing needs an explicit `-PpublishRemote=true`.
- **Package references adapted.** A deprecated alias's `ReplaceWith` quick fix
  (`ReducerForActionType` → `TypedReducer`) imported the upstream
  `org.reduxkotlin.TypedReducer`; it now imports `io.zheref.bankai.udf.redux.TypedReducer`,
  as `reducerForActionType`'s already did. No `org.reduxkotlin` reference remains in code.
- **Bug fixes, each with a test that failed before it:**
  - `ZSubjectOf<T>.send(value)` (BankaiUDF, `rx/Convenience.kt`) was `= this::emit`: it
    returned a function reference and never emitted. It's now a `suspend` function that
    calls `emit(value)` (`SubjectSendTests`).
  - `Instant.endOfDay(timeZone)` (BankaiCore, `parity/Date+Extensions.kt`) took the date in
    `timeZone` but converted 23:59:59 back with the system default zone. It now uses
    `timeZone` for both (`DateExtensionsTests`).
  - The unsubscribe function `createStore` returns (shared by every store variant) didn't
    return when already unsubscribed, so a second call reached `removeAt(-1)` and threw,
    or removed another registration of the same listener. A second call is now a no-op
    (`UnsubscribeTests`, across all four store variants).
  - `createSameThreadEnforcedStore` (BankaiUDF, `redux/CreateSameThreadEnforcedStore.kt`)
    applied its enhancer to the unchecked base store, so the store `applyMiddleware` hands
    to middleware, and the `dispatch` and `getState` the thunk middleware hands to thunks,
    ran unchecked from any thread. The enhancer now builds on a thread-checked store, and
    the outer check on every public call stays (`SameThreadEnforcementTests`).
  - The same store compared thread names (with the `@coroutine#n` suffix stripped): a
    second thread with the same name passed, and renaming the creating thread locked it
    out. It now compares the creating `Thread` by identity and keeps the name for the
    error message only (`SameThreadEnforcementTests`).
  - The same store returned the base store's unsubscribe function unchecked, so it could
    mutate the listener lists from another thread. It is now checked as well
    (`SameThreadEnforcementTests`).
  - `createFlow` (BankaiUDF, `rx/Convenience.kt`) sent with `trySend` into
    `callbackFlow`'s default 64-value buffer and ignored the result, so a fast producer
    lost values and could still complete normally. The buffer is now unlimited, matching
    the TypeScript port's default; a send can then fail only after the flow has ended,
    and that value is dropped on purpose (`CreateFlowBufferTests`).
- Inherited and left as-is: each module's `Main.kt` keeps its public `main()`;
  `ConvenienceTests` keeps a JUnit 4 `@get:Rule` that has no effect under JUnit Jupiter;
  and `createStore`'s "no dispatch while reducing" check stays commented out, so a
  dispatch from inside a reducer (or from another thread mid-dispatch) isn't rejected.
  The `dispatch` KDoc says so. That gap loses state: a nested dispatch from a reducer is
  overwritten by the outer reducer's result. `CreateStoreTests` pins it as a known
  inherited gap (`testANestedDispatchFromAReducerIsOverwrittenByTheOuterResult`), to be
  flipped when the guard is restored.

## Ported after the seed

To bring `BankaiCore` to parity with the other stacks, these modules were ported from the
Swift and TypeScript packages of this monorepo. The Swift files are the
[zheref/BankaiCore](https://github.com/zheref/BankaiCore) seed at `b056f5c` (see
`apple/PROVENANCE.md`); the TypeScript files are that package's port of the same commit
(see `js/PROVENANCE.md`). Where the TypeScript port fixed a Swift defect, this port
follows the TypeScript behaviour.

| Kotlin file (`BankaiCore/src/main/kotlin/`) | Ported from (Swift) | Ported from (TypeScript) | Seed commit |
| --- | --- | --- | --- |
| `flags/FeatureFlags.kt` | `apple/Sources/BankaiCore/FeatureFlags.swift` | `js/src/featureFlags.ts` (`InMemoryFeatureFlagService`) | `b056f5c` |
| `ops/OpStack.kt` | `apple/Sources/BankaiCore/OpStack.swift` | `js/src/opStack.ts` | `b056f5c` |
| `utils/ListGroup.kt` | `apple/Sources/BankaiCore/ListGroup.swift` | `js/src/listGroup.ts` | `b056f5c` |
| `utils/Printable.kt` | `apple/Sources/BankaiCore/Printable.swift` | `js/src/listGroup.ts` | `b056f5c` |
| `parity/Date+Extensions.kt` (additions) | `apple/Sources/BankaiCore/Date+Extensions.swift`, `StandardExtensions.swift` (`oneDayOut`) | `js/src/time.ts` | `b056f5c` |
| `parity/Duration+Extensions.kt` | `apple/Sources/BankaiCore/StandardExtensions.swift` (`readable`, `converted(to:)`), `Date+Extensions.swift` (`digitalDuration`) | `js/src/time.ts` | `b056f5c` |
| `utils/StandardExtensions.kt` (`weeks`, `months`, `years`) | `apple/Sources/BankaiCore/StandardExtensions.swift` | `js/src/time.ts` (`Duration`) | `b056f5c` |
| `utils/Collections.kt` (`first(n)`, `bisect`) | `apple/Sources/BankaiCore/Collections+Extensions.swift` | `js/src/collections.ts` | `b056f5c` |
| `repository/Repository.kt` | `apple/Sources/BankaiCore/Repository.swift`, `Repository+Core.swift`, `ARepositoryOf.swift` | `js/src/repository.ts` | `b056f5c` |
| `repository/RepositoryFlow.kt` | `apple/Sources/BankaiCore/RepositoryFlow.swift` | `js/src/repository.ts` | `b056f5c` |

The tests port `js/test/core.test.ts` and `js/test/repository.test.ts` (themselves ports
of `StandardExtensionsTests.swift`, `DateExtensionsTests.swift`, `RepositoryTests.swift`
and `RepositoryFlowTests.swift`) and add coverage for the rest.

### Deliberate differences

- **Values are immutable.** Swift's `OpStack` and `ListGroup` are structs with `mutating`
  methods; here they are data classes whose mutators return a new value (`pushing`,
  `completed`, `failed`; `appending`, `removingAt`, `replacing`), so they fit a Redux state
  or a `StateFlow`. `FeatureFlagAssignment.state` is a `val` too. `ListGroup` uses Kotlin's
  `size` and `isEmpty()` for Swift's `count` and `isEmpty`.
- **`OpError` is a plain value, not a `Throwable`.** Swift's `OpError` is a struct
  conforming to `Error` and TypeScript's extends `Error`; on the JVM that would put an
  exception, with its captured stack trace, inside `OpStatus.Failed` and so inside
  states. Here it is a data class (`message`, `recoverable`) compared by value, with
  `OpError.from(throwable)` to build one from a caught throwable's message and
  `toException()` returning an `OpException` that carries it, for code that throws.
- **`ListGroup` equality is structural.** Swift and TypeScript compare two groups by
  `key` and `elements` only. A data class that did the same would make a `StateFlow`
  conflate a change to `title` or `isTrimmed` alone, so it would never be delivered.
  Here `equals` and `hashCode` cover every property, and the key-plus-elements
  comparison is `hasSameContentAs`.
- **`Printable` is optional for `ListGroup` keys.** Kotlin can't make `String` conform to an
  interface, so a `ListGroup` accepts any key and names the group with
  `printableDescription` when the key is `Printable`, `toString()` otherwise.
- **Dates take a zone and a clock.** Every helper takes a `TimeZone` (system default, as
  Swift uses `Calendar.current`); `todayAt`, `isWithinLast` and `isWithinNext` take a
  `kotlin.time.Clock` (`Clock.System`). Durations are `kotlin.time.Duration`, and
  `CalendarUnit` stands in for `Calendar.Component`.
- **TypeScript fixes kept:** `readable()` pluralises with `count != 1` ("0 seconds"),
  abbreviates minutes and seconds as `min`/`sec`, and uses 30/365-day bucket edges, so it
  never reads "0 months" or "0 years". A negative duration reads as one `-` before the
  reading of its absolute value, and only when the count is above 0 (`readable()` →
  "-1 minute", `digitalDuration()` → "-01:05"), never a sign on every field ("-1:-5").
  `inWhole(unit)` is TypeScript's `convert()`: it floors, exactly, at the duration's
  full precision (`(-1).nanoseconds.inWhole(CalendarUnit.SECOND)` is `-1`), and an
  infinite duration saturates as the standard `inWhole…` properties do.
  In the repository, `onlyLocally` skips the remotes, a repository without remotes
  completes, a failed retrieve or pull stops the fetch, `save` honours `attemptPush`, and
  the local source's list is never mutated.
- **`RepositoryFlow` runs on coroutines, and `snapshots()` is genuinely cold.** Combine's
  `republish()` becomes `snapshots()`, a cold `Flow` that throws `RepoSyncError`. Every
  collection runs the body afresh and independently, with its own receiver, so `retry`,
  `repeatWhen` and a restarted `shareIn` fetch again, and cancelling one collection leaves
  the others running. TypeScript's `RepositoryFlow` is a single-use async generator (one
  consumer, at most one run; a second `run()`/`snapshots()` throws) and Swift's a
  one-shot subject; a Kotlin `Flow` that threw on its second collection would break the
  operators that re-collect. The callback adapter (`onLocal`/`onRemote`/`onFailure`/
  `onCompletion` + `run(scope)`) stays single-use: `run` collects once, returns its `Job`
  and throws when called again, and `hasCompleted` describes that run only: it turns
  `true` when the run completes or fails, before `onCompletion` or `onFailure` is called
  (so it reads `true` inside them), or, for a job cancelled before or during the run,
  once that job has finished. The body runs in the collector's scope and is cancelled
  when the collector stops or the run completes, where Swift and TypeScript let it run
  on; the collector waits for it, so a body must cooperate with cancellation. The
  `SnapshotReceiver` is handed to the body only: `RepositoryFlow` doesn't implement it,
  as the Swift and TypeScript ones do. However a collection ends (completed, failed,
  cancelled, or stopped early by `first()`), its buffered snapshots are dropped and its
  receiver ignores every later call, without throwing and without keeping the data, so a
  body that kept the receiver cannot fill a channel nobody reads.
- **Cancellation is never a `RepoSyncError`.** In `RepositoryFlow`, the collector's own
  cancellation is never wrapped; any other exception escaping the body (a timeout
  included) fails the run, and so does the `CancellationException` of a body that
  cancelled only its own coroutine, which would otherwise leave the collector waiting:
  the collection's state decides, not the exception's type. `Repository` decides by the caller's state, not the
  throwable's type: anything a source throws while the fetch or save is still active (an
  `Error` such as `NotImplementedError`, or the source's own `withTimeout`) is wrapped as
  that step's `RepoSyncError` (`FailedPulling` for a remote that times out). Once the
  calling coroutine is cancelled, the fetch or save ends with that coroutine's own
  `CancellationException`, whatever the source threw: a source that answers the
  cancellation with another exception (an `IOException` from a closed socket, say) has
  it attached to that cancellation as suppressed, so it never reaches the parent job as
  an uncaught failure. A source that ignores the cancellation and returns normally does
  not carry the fetch or save on: the caller's activity is checked after the local
  source, before and after each remote, so a cancelled fetch pulls no further remote and
  a cancelled save pushes to no further remote and ends with the cancellation, never a
  normal return; a save called already cancelled writes nothing.
- **Fatal JVM errors are never wrapped.** A `VirtualMachineError` (`OutOfMemoryError`,
  `StackOverflowError`, …), a `ThreadDeath` or a `LinkageError` thrown by a source, or
  escaping a `RepositoryFlow` body, propagates as it is, never as a `RepoSyncError`: it
  says the runtime is broken, not that a source failed.
- **`DataSource.prepare()` suspends** (and so does `Repository.prepare()`), where Swift's
  and TypeScript's are synchronous: it exists to open databases and files, which a
  coroutine caller should be able to move off its thread without blocking it.
- **`RepoSyncError`** is a sealed `Exception` (`FailedStoring`, `FailedPushing`,
  `FailedRetrieving`, `FailedPulling`) carrying `originalError` as its `cause`. `save`
  throws it, as Swift and TypeScript do, and the caller wraps the call where it wants a
  value. A cancelled `save` rolls nothing back: the local store and the remotes already
  pushed stay committed, the remotes after the one being pushed are skipped, and the
  caller gets its own cancellation (see above).
- **Not ported:** `Codable` conformances (no serialization library here); `subscript(safe:)`
  (`getOrNull` is in the standard library); `removingTimeInterval` (`instant - duration`);
  `dateComponents`/`DateComponents.asDate`; `Optional: Comparable`; `String.randomUUID`;
  the Combine timers and schedulers in `TimedData.swift` and `AnyScheduler.swift`; and the
  debug `print` calls.

## Not seeded

- The archived repository the epic's plan notes named as a seed is the legacy version of
  Hatsu/Nen, not a component library. Nothing was taken from it (the maintainer's ruling,
  2026-11-22).
- No employer or client code or data is in this package.
