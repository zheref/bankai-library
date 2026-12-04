# Provenance — Apple package (SwiftPM)

Seeded on 2026-11-22 for [zheref/hatsu#618](https://github.com/zheref/hatsu/issues/618).

| Target | Seed source | Commit | Notes |
| --- | --- | --- | --- |
| `BankaiCore` | [zheref/BankaiCore](https://github.com/zheref/BankaiCore) `Sources/BankaiCore`, `Tests/BankaiCoreTests` | `b056f5c` (2025-05-25) | Copied, with one behavioural fix: `AnyPublisher.create` (`TimedData.swift`) was rewritten; see [Moving from the standalone seed package](#moving-from-the-standalone-seed-package). `BankaiCore.swift` (an empty `import Combine` stub) was dropped. `AnyScheduler.swift` is vendored third-party code, now marked with a two-line attribution header; see [NOTICE.md](NOTICE.md). Parity helpers were added later (below). |
| `BankaiApple` | [zheref/BankaiApple](https://github.com/zheref/BankaiApple) `Sources/BankaiApple`, `Tests/BankaiAppleTests` | `a69891e` (2025-05-25) | Copied as-is. Three empty placeholder files were dropped: `BankaiApple.swift`, `Components/TextInput.swift` and `Modifiers/OnReturnPressModifier.swift` (the last two marked as moved into the app). |

## Ported within this monorepo

Modules added after the seed, each ported from a sibling package in this repository.

| Module | Ported from | Notes |
| --- | --- | --- |
| `BankaiUDF` (`apple/Sources/BankaiUDF/*.swift`) | `android/BankaiUDF/src/main/kotlin/redux/*.kt`, with the semantics and tests of `js/src/udf/index.ts` and `js/test/udf.test.ts` | Adapted MIT code (ReduxKotlin, redux.js); see [NOTICE.md](NOTICE.md). |
| `String.camelCase()`, `String.random(length:)` (`apple/Sources/BankaiCore/String+Extensions.swift`) | `android/BankaiCore/src/main/kotlin/utils/Strings.kt`, `js/src/strings.ts` | Default length 11, as in both. |
| `listMixing`, `Array.plusElements(of:)` (`apple/Sources/BankaiCore/Collections+Extensions.swift`) | `android/BankaiCore/src/main/kotlin/utils/Collections.kt`, `js/src/collections.ts` | Kotlin's `plusElementsOf(list)` is spelled `plusElements(of:)`. |
| `ZBinding` (`apple/Sources/BankaiCore/ZBinding.swift`) | `android/BankaiCore/src/main/kotlin/parity/Standard.kt`, `js/src/binding.ts` | Keeps the Kotlin name so it never collides with `SwiftUI.Binding`. |

Both standalone repositories were extracted from the polyglot
[zheref/Bankai](https://github.com/zheref/Bankai) monorepo (`Swift/BankaiCore`,
`Swift/BankaiApple`, last touched `46c94d7`). The standalone copies are the newer of the
two: they add the `FeatureFlags.swift` doc comments, and `BankaiApple` depends on
`BankaiCore`. That makes them the seed.

## What changed in the move

- One package, `BankaiLibrary`, with three products: `BankaiCore` and `BankaiApple` from
  the seeds, and `BankaiUDF`, ported within this monorepo. Its manifest is the
  repository-root `Package.swift`, because SwiftPM resolves a package at its
  repository's root. The old remote `BankaiCore` dependency on `branch: "main"` became
  an in-package target dependency.
- Platforms take the **higher** floor of the two seeds, because SwiftPM's `platforms`
  apply to the whole package. That means `BankaiCore` moves from iOS 13 to iOS 15 (with
  tvOS and Mac Catalyst 15) to match `BankaiApple`, and a BankaiCore-only consumer
  inherits the higher floor. macOS stays at 10.15 and watchOS at 6. The maintained
  consumer deploys to iOS 17.0+ and macOS 12.4+, so it's unaffected.
- Swift settings: `BankaiCore` and `BankaiApple` keep the Swift 5 language mode with the
  `StrictConcurrency` experimental flag, as in both seeds. `BankaiUDF` and its tests,
  new here, compile in the Swift 6 language mode.
- Platforms: the manifest lists tvOS and watchOS for the whole package, as the seeds did,
  but `BankaiApple` doesn't build for them, and neither did its seed: the files involved
  are unchanged from it (UIKit colours and `UIDevice` those platforms lack, and an AppKit
  import outside macOS). The README's platform table says so; `BankaiCore` and
  `BankaiUDF` build for every listed platform.

## Moving from the standalone seed package

`AnyPublisher.create(_:)` in `TimedData.swift` is the one seeded API whose behaviour
changed. The seed started the collector from `handleEvents(receiveSubscription:)` and
sent into one `PassthroughSubject` shared by every subscriber. As a result it delivered
nothing a collector sent synchronously, not even the completion; it dropped any value
sent while the subscriber had no demand; a second subscriber saw the first one's
events; and the `send` closure was non-escaping, so a collector couldn't keep it to send
later. Now:

- each subscriber gets its own subscription and its own run of the collector, started
  once it is attached;
- values are buffered and released strictly by demand, in order, and a completion or
  failure follows the values sent before it. The buffer is unbounded: a collector that
  outpaces demand grows memory until the subscriber requests more or cancels;
- `send` is `@escaping`, so a collector can send later and from any thread (closure
  collectors compile unchanged; a collector passed as a function reference needs its
  parameter marked `@escaping`);
- nothing reaches the subscriber after the completion, or after a cancel made on the
  delivering thread or from inside `receive`; a cancel from another thread can't stop a
  delivery already under way, so that one value or completion may still arrive, as with
  Combine's own publishers. The collector's `AnyCancellable` is cancelled exactly once:
  on cancel, or right after the completion is delivered. The seed cancelled it only on
  cancel, so a cancellation handler with side effects now also runs when the stream
  completes.

## BankaiUDF: deliberate differences from Kotlin and TypeScript

The three stores share one design (`createStore`, middleware, thunks, sequential
`combineReducers`); these differences are deliberate.

| Topic | Kotlin (`android/BankaiUDF`) | TypeScript (`js/src/udf`) | Swift (`BankaiUDF`) |
| --- | --- | --- | --- |
| Action type | Untyped `Store<State>`; `asTyped()` wraps it in a `TypedStore<State, Action>` | `Store<S, A = unknown, D = Dispatcher<A>>`; the third parameter types a thunk-capable `dispatch` | `Store<State, Action>`, with `AnyStore<State>` for untyped actions |
| Built-in `INIT` / `REPLACE` with typed actions | Reach the reducer, since actions are `Any`; a `typedReducer` skips them | Typed into every reducer: `Reducer<S, A>` takes `A \| InternalAction`, so a reducer has to handle them | Reach the reducer only when `Action` can hold them (`Any`, or a protocol `ActionTypes` conforms to). Middleware sees `REPLACE` but never `INIT`, which the bare store dispatches before the chain exists |
| An action of another type at the end of the chain | Not possible (untyped) | Not checked | Throws `StoreError.unexpectedAction` |
| Reading state during a reduce | Throws | Throws | Permitted, never throws: returns the pre-reduce state |
| (Un)subscribing during a reduce | Throws | Throws | Permitted, never throws: takes effect from the next dispatch. Listeners are snapshotted when the action reaches the reducer, so a middleware that (un)subscribes before calling `next` changes who that same action notifies; a listener's own dispatch takes a fresh snapshot while the outer dispatch finishes its own |
| Dispatch from a reducer | Allowed (the guard is disabled), so the nested result is overwritten | Throws | Throws `StoreError.dispatchWhileReducing` before any middleware runs, through the store, a `MiddlewareAPI` or a thunk's `dispatch`, so a reducer can't start a thunk |
| `replaceReducer` from a reducer | Swaps, then dispatches | Swaps, then throws | Throws before swapping, so nothing changes |
| What a middleware receives | The `Store` | A store object whose `dispatch` forwards to the whole chain | A `MiddlewareAPI` (dispatch and state), as in Redux; it doesn't keep the store alive and throws `storeReleased` after it |
| Replacing dispatch | `dispatch` is a public `var` | `dispatch` is an assignable property | Not possible; an enhancer returns `Store(_:wrappingDispatch:)` |
| `REPLACE` | Dispatched past the middleware | Dispatched past the middleware, as in redux.js | Through the middleware chain |
| Thunks | A bare function `Thunk<State>` | A bare function, with a typed `ThunkDispatch` | A `Thunk<State, Action>` value with a typed `ThunkDispatch`; one for another `State` isn't run and throws `nonPlainAction` |
| Misuse | `IllegalStateException` / `IllegalArgumentException` | `Error` / `TypeError` | A thrown `StoreError`; on the store only `dispatch`, `replaceReducer` and `createStore` throw |
| `combineReducers` | In sequence | In sequence | In sequence (all three differ from redux.js's keyed form) |
| Threading | `createSameThreadEnforcedStore` checks at run time | Single-threaded | Not `Sendable`; the Swift 6 compiler confines it to one isolation domain |

## Not seeded

- The archived repository the epic's plan notes named as a seed is the legacy version of
  Hatsu/Nen, not a component library. Nothing was taken from it (the maintainer's ruling,
  2026-11-22).
- No employer or client code or data is in this package.
