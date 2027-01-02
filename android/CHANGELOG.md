# Changelog — Android / JVM package

All notable changes to `io.zheref.bankai.core:BankaiCore` and
`io.zheref.bankai.udf:BankaiUDF`. Tags are `android/vX.Y.Z`.

## [Unreleased]

### Added

- `BankaiCore` and `BankaiUDF`, seeded from zheref/BankaiAndroid@abe302d, built as one
  Gradle build with `maven-publish` (see PROVENANCE.md). Proposed first release:
  `android/v0.1.0`.
- `BankaiCore` reaches parity with the Swift and TypeScript cores (ported files are listed
  in PROVENANCE.md):
  - Feature flags: `FeatureFlag`, `FeatureFlagState`, `FeatureFlagAssignment`,
    `FeatureFlagService`, `InMemoryFeatureFlagService`.
  - `OpStack`, `Op`, `OpStatus`, `OpError` (a plain value, not a `Throwable`, with
    `OpError.from(throwable)` and `toException()` → `OpException`); `ListGroup` (structurally equal, with
    `hasSameContentAs` for the key-and-elements comparison) and `Printable`.
  - `Instant.startOfDay`, `businessStartOfDay`, `Instant.todayAt`, `isWithinLast`,
    `isWithinNext`, `oneDayOut`, `hoursUponDay`, `minutesUponDay`, `digitalTime`;
    `Duration.readable`, `digitalDuration` (a negative duration reads as one `-` before
    its absolute value, as in TypeScript), `inWhole` with `CalendarUnit` (floors exactly,
    at the duration's full precision, as TypeScript's `convert()` does: one nanosecond
    below zero is `-1` second; an infinite duration saturates to `Long.MAX_VALUE` or
    `Long.MIN_VALUE`);
    `Int.weeks`, `Int.months`, `Int.years`; `List.first(n)`, `Iterable.bisect` and
    `Bisection`.
  - `Repository`, `RepositoryFlow` (`snapshots()` is a cold `Flow` that fetches afresh on
    every collection; `run(scope)` is a one-run callback adapter), `RepoSnapshot`,
    `RepoSyncError`, `SnapshotReceiver` and the `Filter`, `Traceable`, `DataSource` (a
    `suspend fun prepare()`), `LocalDataSource`, `RemoteDataSource` interfaces. A
    cancelled `fetch` or `save` ends with the caller's own `CancellationException`, with
    any other exception the source threw on cancellation attached as suppressed, and a
    cancelled `fetch` pulls no further remote, and a cancelled `save` pushes to no further
    remote and still ends with that cancellation, even when a source ignored the
    cancellation and returned normally (a `save` called already cancelled writes nothing);
    a fatal
    JVM error from a source (`VirtualMachineError`, `ThreadDeath`, `LinkageError`)
    propagates unwrapped, never as a `RepoSyncError`; a `RepositoryFlow` body that
    cancels only its own coroutine fails the run with `RepoSyncError.FailedRetrieving`
    instead of leaving the collector waiting; once a collection ends, however it ends
    (`first()` included), its buffered snapshots are dropped and a `SnapshotReceiver` the
    body kept ignores every later call; `RepositoryFlow.hasCompleted`
    reads `true` inside `onCompletion` and `onFailure`.
- Tests for BankaiUDF's Redux core (`createStore`, typed and same-thread-enforced stores,
  `applyMiddleware`, `combineReducers`, `compose`, thunks), which shipped untested.

### Changed

- `BankaiUDF` now declares `BankaiCore` as a runtime dependency (it was `compileOnly` in
  the seed).
- `kotlinx-datetime` (BankaiCore) and `kotlinx-coroutines-core` (BankaiUDF) are now `api`
  (POM `compile` scope), because their types are part of the public API.
- `BankaiCore` now depends on `kotlinx-coroutines-core` as `api`, because
  `RepositoryFlow` exposes `Flow`, `Job` and `CoroutineScope`.
- `kotlinx-coroutines-core` and `-test` move from 1.6.4 to 1.10.2 in both artifacts. The
  version is declared once (`coroutinesVersion` in `gradle.properties`), so the package
  carries one coroutines version. Consumers resolve at least 1.10.2.
- Both modules compile in Kotlin's strict explicit-API mode (`explicitApi()`): every
  public declaration states its visibility and type. The public surface is unchanged;
  declarations the seed left implicitly public are now explicitly `public`.
- Remote publishing is opt-in: the `GitHubPackages` repository is registered only with
  `-PpublishRemote=true` as well as `GITHUB_ACTOR` and `GITHUB_TOKEN`, so credentials in
  the environment no longer make `./gradlew publish` live. `publishToMavenLocal` is
  unchanged.
- Every published jar (binary, sources, javadoc) now carries the repository `LICENSE` and
  `NOTICE.md` in `META-INF/`.
- **Breaking for callers outside a coroutine:** `ZSubjectOf<T>.send(value)` (BankaiUDF) is
  now a `suspend` function (see *Fixed*); it used to compile anywhere and do nothing.
- The deprecated `ReducerForActionType` alias's quick fix now imports this package's
  `TypedReducer` instead of the upstream `org.reduxkotlin` one.

### Fixed

- `ZSubjectOf<T>.send(value)` (BankaiUDF) now emits the value. It was `= this::emit`,
  which returned a function reference and emitted nothing; it is now a `suspend` function.
- `Instant.endOfDay(timeZone)` (BankaiCore) converts 23:59:59 back to an instant in the
  given `timeZone`, not the system default.
- Calling a store's unsubscribe function a second time is a no-op. It used to throw
  `IndexOutOfBoundsException` (`removeAt(-1)`), or remove another registration of the
  same listener; this applied to every store variant.
- `createSameThreadEnforcedStore` (and its typed variant) now refuses another thread
  everywhere it hands out the store: the store middleware receives, the `dispatch` and
  `getState` a thunk receives, and every unsubscribe function `subscribe` returns. Each
  used to run unchecked, so a middleware or thunk that kept them, or a caller that
  unsubscribed from another thread, could use the non-thread-safe store concurrently.
- `createSameThreadEnforcedStore` compares the creating `Thread` by identity instead of by
  name. A second thread given the same name used to pass the check, and renaming the
  creating thread used to lock it out of its own store.
- `createFlow` (BankaiUDF) no longer drops values. It sent with `trySend` into
  `callbackFlow`'s default buffer of 64 and ignored the result, so a fast producer lost
  values and could still complete normally. The buffer is now unlimited (no value is lost;
  memory grows while the collector lags), and a value sent after the flow has ended is
  dropped on purpose. The signature is unchanged.
