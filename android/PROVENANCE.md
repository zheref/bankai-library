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
- Unchanged: Kotlin 2.3.20, `jvmToolchain(17)`, kotlinx-datetime 0.7.1,
  kotlinx-coroutines 1.6.4, and the `-opt-in=kotlin.time.ExperimentalTime` flag on
  BankaiCore.
- **Public-API dependencies are `api`.** The seed had them `implementation`:
  `kotlinx-datetime` in BankaiCore and `kotlinx-coroutines-core` in BankaiUDF. Their
  types appear in public signatures (`asLocalTime(): LocalTime`, `createFlow(…): Flow<T>`),
  so as `runtime`-scope POM dependencies a consumer couldn't compile calls to them. The
  `includeBuild` setup had hidden that.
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
  The `dispatch` KDoc says so.

## Not seeded

- The archived repository the epic's plan notes named as a seed is the legacy version of
  Hatsu/Nen, not a component library. Nothing was taken from it (the maintainer's ruling,
  2026-11-22).
- No employer or client code or data is in this package.
