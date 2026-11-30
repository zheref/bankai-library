# Bankai Library — Android / JVM (Gradle, Maven)

Two pure-JVM Kotlin artifacts, released together under one version:

| Artifact | Purpose |
| --- | --- |
| `io.zheref.bankai.core:BankaiCore` | Core primitives shared with the Swift and TypeScript packages: feature flags, operation tracking (`OpStack`), grouped lists (`ListGroup`), a local-first `Repository` over coroutines, date and duration helpers (kotlinx-datetime, `kotlin.time`), string and collection helpers, thread helpers, `ZBinding` and other parity types. |
| `io.zheref.bankai.udf:BankaiUDF` | Unidirectional data flow: a Redux-style `Store` (`createStore`, `createSameThreadEnforcedStore`, typed variants), `applyMiddleware`, `combineReducers`, thunks, and `createFlow` over coroutines. Depends on `BankaiCore`. |

Both target JDK 17 bytecode (class-file version 61), so Android modules on
`JavaVersion.VERSION_17` can consume them. They're compiled with Kotlin 2.3.20, so
consumers need **Kotlin 2.2 or newer** to read their metadata. `kotlinx-datetime` 0.7.1
(BankaiCore) and `kotlinx-coroutines-core` 1.10.2 (both artifacts, one version, set once
as `coroutinesVersion` in `gradle.properties`) appear in public signatures, so they're
published as `compile`-scope (`api`) dependencies.

## Install

```kotlin
dependencies {
    implementation("io.zheref.bankai.core:BankaiCore:0.1.0")
    implementation("io.zheref.bankai.udf:BankaiUDF:0.1.0")
}
```

Add the repository the release was published to (see *Publishing* below).

## What's in BankaiCore

| Package (`io.zheref.bankai.core.…`) | Contents |
| --- | --- |
| `flags` | `FeatureFlag`, `FeatureFlagState`, `FeatureFlagAssignment`, the `FeatureFlagService` interface and `InMemoryFeatureFlagService`. |
| `ops` | `Op`, `OpStatus`, `OpError` and `OpStack`: an immutable stack of operations that counts progress, collects failure messages and resets once everything resolves. `OpError` is a plain value (message, `recoverable`), never a `Throwable` in state; `OpError.from(throwable)` builds one and `toException()` gives an `OpException` to throw. |
| `repository` | `Repository` over a `LocalDataSource` and any number of `RemoteDataSource`s. `fetch` delivers the local snapshot, then one snapshot per remote merged by `Traceable.updatedAt`, through a `RepositoryFlow`: `snapshots()`, a cold `Flow` that fetches afresh on every collection (so `retry` and `shareIn` work), or the one-run callback adapter `onLocal`/`onRemote`/`onFailure`/`onCompletion` + `run(scope)`. `prepare()` suspends. `save` stores, then pushes. Failures are `RepoSyncError`. |
| `parity` | `Instant` helpers (`startOfDay`, `endOfDay`, `businessStartOfDay`, `Instant.todayAt`, `isWithinLast`/`isWithinNext`, `oneDayOut`, `hoursUponDay`, `minutesUponDay`, `digitalTime`, …), each taking a `TimeZone` and, where it reads the clock, a `kotlin.time.Clock`. `Duration.readable()`, `digitalDuration()` and `inWhole(CalendarUnit)`. `ZBinding`, `Result` and the `Z…` typealiases. |
| `utils` | `ListGroup` (structural equality; `hasSameContentAs` compares key and elements only, as the other stacks' equality does) and `Printable`; `listMixing`, `plusElementsOf`, `List.first(n)`, `Iterable.bisect`; `Int.seconds`/`minutes`/`weeks`/`months`/`years`; `camelCase`; thread helpers. |

Months are 30 days and years 365 days wherever a duration is built or read, as in the
Swift and TypeScript packages.

### Moving off the `bankai/` submodule

Submodule consumers today `includeBuild("bankai/BankaiCore")` and
`includeBuild("bankai/BankaiUDF")`. The coordinates are unchanged, so moving over takes
three steps: delete the two `includeBuild` lines and the submodule, add the published
repository, and declare the two dependencies at the released version.

## Versioning and release

- [SemVer](https://semver.org). The single version lives in `gradle.properties`
  (`bankaiVersion`), and both artifacts always share it.
- Releases are tagged `android/vX.Y.Z`. That prefix keeps the tag out of the bare `X.Y.Z`
  namespace SwiftPM uses for the Apple package, so each stack versions independently.
- Changes are recorded in [CHANGELOG.md](CHANGELOG.md).

### Publishing

The build carries `maven-publish` (jar, sources jar, javadoc jar, POM). Every jar carries
the repository `LICENSE` and [NOTICE.md](NOTICE.md) in `META-INF/`.
`./gradlew publishToMavenLocal` works anywhere and needs no property or credentials. The
**public registry is still the maintainer's decision**, made before the first tag:

- **GitHub Packages**: wired already, and opt-in. The `GitHubPackages` repository (and so
  its `publish…ToGitHubPackagesRepository` tasks) exists only when the build is run with
  `-PpublishRemote=true` *and* `GITHUB_ACTOR` and `GITHUB_TOKEN` are set:
  `./gradlew publish -PpublishRemote=true`. Credentials in the environment alone don't
  register it, so a shell with a token exported can't publish by accident; the property
  without the credentials fails the build. Consumers need a GitHub token to resolve from
  it, even for a public repository.
- **Maven Central**: anonymous resolution for every consumer. It needs the `io.zheref`
  namespace verified on Sonatype Central and a signing key, and it would add the
  signing/Central publishing plugin. The POM description and the sources and javadoc
  jars Central requires are already produced. The javadoc jar is empty until Dokka is
  added.

Nothing is published until the maintainer says go.

## Develop

```sh
cd android
./gradlew build                  # compile + tests (JDK 17 toolchain, auto-provisioned)
./gradlew publishToMavenLocal    # inspect the artifacts in ~/.m2
```

Both modules compile in Kotlin's strict explicit-API mode: a new public declaration
must say `public` (or be `internal`/`private`), so nothing joins the published API by
default.

Seed sources and every change made in the move: [PROVENANCE.md](PROVENANCE.md).
Third-party notices: [NOTICE.md](NOTICE.md).
