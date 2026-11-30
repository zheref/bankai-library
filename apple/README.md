# Bankai Library — Apple (SwiftPM)

Three library products from one package:

- **`BankaiCore`**: platform-agnostic Swift primitives. `Repository` /
  `RepositoryFlow` (local-first with remote reconciliation), `FeatureFlag*`, `ListGroup`,
  `OpStack`, time and date helpers, the type-erased Combine schedulers, string helpers
  (`camelCase()`, `String.random(length:)`), collection helpers (`listMixing`,
  `plusElements(of:)`, `subscript(safe:)`, `first(_:)`, `bisect(given:)`) and `ZBinding`,
  a get/set pair that doesn't depend on SwiftUI.
- **`BankaiApple`**: SwiftUI building blocks on top of it. `StyleTheme` / `Palette` /
  `DesignLanguage`, `SettingsCard`, `SettingsElement`, `SymbolIcon`, view modifiers,
  navigation helpers and `OSEnv`.
- **`BankaiUDF`**: unidirectional data flow, the same Redux-style store the Kotlin and
  TypeScript packages ship. `createStore`, `applyMiddleware`, `middleware`,
  `combineReducers` (reducers run in sequence), `compose`, `typedReducer` and a thunk
  middleware (`createThunkMiddleware`, `Thunk`). It depends on nothing else in the package.

## Install

```swift
// Package.swift
dependencies: [
    .package(url: "https://github.com/zheref/bankai-library", from: "0.1.0"),
],
targets: [
    .target(name: "MyApp", dependencies: [
        .product(name: "BankaiCore", package: "bankai-library"),
        .product(name: "BankaiApple", package: "bankai-library"),
        .product(name: "BankaiUDF", package: "bankai-library"),
    ]),
]
```

In Xcode, use **File › Add Package Dependencies…** with
`https://github.com/zheref/bankai-library` and an **Up to Next Major** rule.

**Migrating from the standalone packages:** first remove the old `zheref/BankaiCore` and
`zheref/BankaiApple` package references. If they stay alongside, the project gets two
`BankaiCore` modules and fails to resolve. Then link both products from
`bankai-library`; the `import` lines don't change.

Minimums: iOS 15, macOS 10.15, tvOS 15, watchOS 6, Mac Catalyst 15. Swift tools 6.0.

| Product | iOS | macOS | Mac Catalyst | tvOS | watchOS |
| --- | --- | --- | --- | --- | --- |
| `BankaiCore` | yes | yes | yes | yes | yes |
| `BankaiUDF` | yes | yes | yes | yes | yes |
| `BankaiApple` | yes | yes | yes | no | no |

`BankaiApple` doesn't build for tvOS or watchOS yet. Its default palette uses UIKit
system colours that tvOS and watchOS don't have, `OSEnv` reads `UIDevice`, and one file
imports AppKit outside macOS. Making it build there means choosing a palette for those
platforms, which is a design decision still open.

Link only the products you use.

## Using `BankaiUDF`

```swift
import BankaiUDF

enum CounterAction { case increment, reset }

let reducer: Reducer<Int> = typedReducer { (count: Int, action: CounterAction) in
    switch action {
    case .increment: return count + 1
    case .reset: return 0
    }
}

let store = try createStore(reducer, 0, applyMiddleware(createThunkMiddleware()))
try store.subscribe { print("state changed") }
try store.dispatch(CounterAction.increment)
try store.dispatch(Thunk<Int> { dispatch, getState, _ in
    if try getState() > 10 { _ = try dispatch(CounterAction.reset) }
    return ()
})
```

- **Concurrency.** A `Store` is not thread-safe and not `Sendable`, like the Kotlin
  `createStore`. Create it and use it from one isolation domain, usually the main actor.
  In the Swift 6 language mode the compiler stops it from crossing to another one. Async
  work started by a thunk has to hop back to that domain before it dispatches.
- **Errors instead of traps.** Misuse throws a `StoreError`: reading, subscribing or
  dispatching while a reducer runs, dispatching while middleware is being built, and a
  `Thunk` that no thunk middleware handled. That's why `dispatch`, `getState` and
  `subscribe` are `throws`.
- **Thunks are values.** Swift can't tell a closure from any other value at run time, so
  async actions are wrapped in `Thunk<State>` rather than dispatched as bare functions.

## Versioning and release

- Versions follow [SemVer](https://semver.org). Releases are tagged with **bare** semantic
  versions (`0.1.0`), because SwiftPM resolves nothing else. That tag namespace belongs to
  this package alone: the Android and JS packages tag `android/vX.Y.Z` and `js/vX.Y.Z`.
- Publishing *is* the tag: once `X.Y.Z` is pushed, consumers can resolve it. There's no
  registry upload. Tags are cut only on the maintainer's go.
- Changes are recorded in [CHANGELOG.md](CHANGELOG.md).

## Develop

```sh
swift build && swift test           # macOS
xcodebuild -scheme BankaiLibrary-Package -destination 'generic/platform=iOS Simulator' build
```

Seed sources and every change made in the move: [PROVENANCE.md](PROVENANCE.md).
