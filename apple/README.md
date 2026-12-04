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
- **`BankaiUDF`**: unidirectional data flow. It is the cross-stack parity primitive: the
  same Redux-style store the Kotlin and TypeScript packages ship, so one app's state logic
  reads the same on every stack. `createStore`, `applyMiddleware`, `middleware`,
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
`bankai-library`; the `import` lines don't change. `AnyPublisher.create` behaves
differently from the standalone `BankaiCore`: see
[PROVENANCE.md](PROVENANCE.md#moving-from-the-standalone-seed-package).

Minimums: iOS 15, macOS 10.15, tvOS 15, watchOS 6, Mac Catalyst 15. Swift tools 6.0.

| Product | iOS | macOS | Mac Catalyst | tvOS | watchOS |
| --- | --- | --- | --- | --- | --- |
| `BankaiCore` | yes | yes | yes | yes | yes |
| `BankaiUDF` | yes | yes | yes | yes | yes |
| `BankaiApple` | yes | yes | yes | no | no |

`BankaiApple` doesn't build for tvOS or watchOS yet, as in its seed: the files involved
are unchanged from it (see [PROVENANCE.md](PROVENANCE.md#what-changed-in-the-move)). Its
default palette uses UIKit system colours that tvOS and watchOS don't have, `OSEnv` reads
`UIDevice`, and one file imports AppKit outside macOS. Making it build there means choosing a palette for those
platforms, which is a design decision still open.

Link only the products you use.

## Using `BankaiUDF`

```swift
import BankaiUDF

enum CounterAction { case increment, reset }

func counter(_ count: Int, _ action: CounterAction) -> Int {
    switch action {
    case .increment: return count + 1
    case .reset: return 0
    }
}

let store = try createStore(counter, 0, applyMiddleware(createThunkMiddleware()))
let unsubscribe = store.subscribe { print("state changed") }
try store.dispatch(.increment)
try store.dispatch(Thunk { dispatch, getState, _ in
    if try getState() > 10 { try dispatch(.reset) }
    return ()
})
unsubscribe()
```

`createStore` infers `Store<Int, CounterAction>` from the reducer: `dispatch` takes a
`CounterAction` or a `Thunk<Int, CounterAction>`, and nothing else compiles. When one store
has to take actions of several types, use `AnyStore<State>` (`Store<State, Any>`) with
`AnyReducer<State>` reducers, built from typed ones with `typedReducer`, or make `Action`
a protocol your action types conform to. The built-in `ActionTypes` (`.initialize`,
`.replace`) reach a reducer only when its `Action` can hold them, so a reducer over an
`enum` of its own never sees them. Middleware sees `.replace`, but never `.initialize`:
the store dispatches it before the middleware chain exists.

Middleware is untyped underneath, as in Redux: it receives a `MiddlewareAPI<State>` (the
whole dispatch chain and the state), never the store, and one middleware serves every
store of its `State`.

### What throws, and what is always permitted

- **Never throws, allowed at any time:** reading `state` / `getState()`, `subscribe` and
  unsubscribing. From inside a reducer, `state` is the state from before that reduce.
  Listeners are snapshotted when the action reaches the reducer, at the end of the
  middleware chain: a listener added or removed from a reducer or from another listener
  takes effect from the next dispatch, while one a middleware adds or removes before it
  calls `next` already counts for that action. A listener that dispatches starts a new
  dispatch with its own snapshot, and the outer dispatch still calls every listener in
  its snapshot, even one removed meanwhile. The Kotlin and TypeScript stores throw for
  (un)subscribing and reading the state during a reduce; reading the state in a SwiftUI
  `body` shouldn't need a `try`.
- **Throws:** `dispatch` and `replaceReducer`. A reducer or a middleware may throw; a
  reducer that throws leaves the state unchanged and notifies no listener. Calling either
  from inside a reducer throws `StoreError.dispatchWhileReducing` and changes nothing; so
  does a dispatch through a `MiddlewareAPI` or a thunk's `dispatch`, and the refusal
  comes before any middleware runs, so a reducer can't start a thunk. A `Thunk` that no
  thunk middleware handled throws `StoreError.nonPlainAction`.
- **`MiddlewareAPI` and a thunk's `dispatch` / `getState`** also throw
  `StoreError.storeReleased` once the store is gone, for instance in an async thunk that
  outlived its store.

### Thunks are inline effects

A `Thunk` runs synchronously inside `dispatch`, and its result is what `dispatch`
returns; that's the design of the port, the same in Kotlin and TypeScript, and there's no
separate effects system. Swift can't tell a closure from any other value at run time, so
thunks are wrapped in `Thunk<State, Action>` rather than dispatched as bare functions. For
async work, a thunk starts a `Task`.

### Concurrency

A `Store` is not thread-safe and not `Sendable`, like the Kotlin `createStore`. Create it
and use it from one isolation domain, usually the main actor; in the Swift 6 language
mode the compiler stops it from crossing to another one. Async work has to hop back to
that domain before it dispatches. Build the thunk in the store's isolation, and the
`Task` it starts inherits it:

```swift
@MainActor
func loadFeed(from service: FeedService) -> Thunk<Feed, FeedAction> {
    Thunk { dispatch, _, _ in
        try dispatch(.loading)
        // Built on the main actor, so this Task runs there too: after the await it is
        // back on the main actor before it dispatches.
        return Task {
            let items = await service.fetch()
            try dispatch(.loaded(items))
        }
    }
}
```

### Observing a store from SwiftUI

`BankaiUDF` ships no SwiftUI observation adapter: it stays the same store as on the other
stacks. A consumer writes the adapter it needs on top of `subscribe`, for example:

```swift
@MainActor
final class StoreObserver<State, Action>: ObservableObject {
    @Published private(set) var state: State
    private var unsubscribe: StoreSubscription?

    init(_ store: Store<State, Action>) {
        state = store.state
        unsubscribe = store.subscribe { [weak self, weak store] in
            if let store { self?.state = store.state }
        }
    }

    /// Ends the observation: the store drops the listener. Call it when the observer's
    /// owner goes away (for a view, from `onDisappear`); calling it again is a no-op.
    func stop() {
        unsubscribe?()
        unsubscribe = nil
    }
}
```

The weak captures keep the listener from retaining the observer or the store, but the
store keeps the listener itself until its subscription is called. An observer of a store
that outlives it has to call `stop()` when observation ends, on the main actor like the
rest of the class; otherwise every observer ever created stays in the store's listener
list and runs on every dispatch.

Both snippets are compiled and run by `apple/Tests/BankaiUDFTests/ConcurrencyTests.swift`.

### A custom store enhancer

`applyMiddleware` covers most needs. A custom enhancer can't replace a store's dispatch;
it returns a new store that shares the state and wraps dispatch:

```swift
let logging: StoreEnhancer<Int, CounterAction> = { create in
    { reducer, preloadedState in
        let base = try create(reducer, preloadedState)
        return Store(base) { next in
            { action in print("dispatching", action); return try next(action) }
        }
    }
}
```

How the Swift store differs from the Kotlin and TypeScript ones, and why:
[PROVENANCE.md](PROVENANCE.md#bankaiudf-deliberate-differences-from-kotlin-and-typescript).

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
