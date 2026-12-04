//
//  ConcurrencyTests.swift
//  BankaiUDFTests
//
//  The README's concurrency and observation examples, compiled in the Swift 6 language
//  mode (see Package.swift) so the compiler checks their isolation.
//

#if canImport(Combine)
import Combine
import Testing
import BankaiUDF

private struct Feed: Equatable {
    var items: [String] = []
    var isLoading = false
}

private enum FeedAction {
    case loading
    case loaded([String])
}

private func feedReducer(_ state: Feed, _ action: FeedAction) -> Feed {
    switch action {
    case .loading: return Feed(items: state.items, isLoading: true)
    case .loaded(let items): return Feed(items: items, isLoading: false)
    }
}

/// Work that finishes off the main actor.
private actor FeedService {
    func fetch() async -> [String] { ["first", "second"] }
}

// README: "Async thunks"
@MainActor
private func loadFeed(from service: FeedService) -> Thunk<Feed, FeedAction> {
    Thunk { dispatch, _, _ in
        try dispatch(.loading)
        // Built on the main actor, so this Task runs there too: after the await it is
        // back on the main actor before it dispatches.
        return Task {
            let items = await service.fetch()
            if #available(macOS 14, iOS 17, tvOS 17, watchOS 10, *) { MainActor.assertIsolated() }
            try dispatch(.loaded(items))
        }
    }
}

// README: "Observing a store from SwiftUI"
@MainActor
private final class StoreObserver<State, Action>: ObservableObject {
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

@Suite("concurrency")
@MainActor
struct ConcurrencyTests {

    @Test("an async thunk built on the main actor dispatches back on the main actor")
    func asyncThunkHopsBack() async throws {
        let store = try createStore(feedReducer, Feed(), applyMiddleware(createThunkMiddleware()))
        let task = try #require(try store.dispatch(loadFeed(from: FeedService())) as? Task<Void, Error>)
        #expect(store.state == Feed(items: [], isLoading: true))
        try await task.value
        #expect(store.state == Feed(items: ["first", "second"], isLoading: false))
    }

    @Test("a subscribe-based observer republishes the state and does not retain the store")
    func observer() throws {
        weak var weakStore: Store<Feed, FeedAction>?
        let observer: StoreObserver<Feed, FeedAction>
        do {
            let store = try createStore(feedReducer, Feed())
            observer = StoreObserver(store)
            var published = 0
            let cancellable = observer.objectWillChange.sink { published += 1 }
            try store.dispatch(.loaded(["one"]))
            #expect(observer.state.items == ["one"])
            #expect(published == 1)
            cancellable.cancel()
            weakStore = store
        }
        #expect(weakStore == nil)
        #expect(observer.state.items == ["one"])
    }

    @Test("stopping an observer removes its listener from a store that outlives it")
    func observerStops() throws {
        let store = try createStore(feedReducer, Feed())
        let observer = StoreObserver(store)
        var published = 0
        let cancellable = observer.objectWillChange.sink { published += 1 }
        try store.dispatch(.loaded(["one"]))
        #expect(published == 1)

        observer.stop()
        // The observer is still alive, and its listener only holds it weakly: if the
        // store still had the listener, this dispatch would republish the state.
        try store.dispatch(.loaded(["two"]))
        #expect(published == 1)
        #expect(observer.state.items == ["one"])
        #expect(store.state.items == ["two"])

        observer.stop()  // a second stop is a no-op
        cancellable.cancel()
    }
}
#endif
