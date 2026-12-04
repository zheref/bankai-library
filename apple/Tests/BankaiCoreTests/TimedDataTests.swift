//
//  TimedDataTests.swift
//  BankaiCoreTests
//
//  Only the deterministic parts. The timer publishers (`secondsCounter`, `countdown`,
//  `Date.flow`) tick once a second on a run loop and are left untested.
//

#if canImport(Combine)
import Combine
import Foundation
import Testing
@testable import BankaiCore

private struct Failure: Error, Equatable {}

struct TimedDataTests {

    @Test("create delivers what a synchronous collector sends, then finishes")
    func createDeliversValues() {
        var values: [Int] = []
        var finished = false
        let cancellable = testPublisher.sink(
            receiveCompletion: { if case .finished = $0 { finished = true } },
            receiveValue: { values.append($0) }
        )
        #expect(values == [0, 1, 2, 3, 4, 5, 6])
        #expect(finished)
        cancellable.cancel()
    }

    @Test("create forwards a failure")
    func createForwardsFailure() {
        let publisher: AnyPublisher<Int, Failure> = .create { send in
            send(.value(1))
            send(.failure(Failure()))
            return AnyCancellable {}
        }
        var values: [Int] = []
        var failure: Failure?
        let cancellable = publisher.sink(
            receiveCompletion: { if case .failure(let error) = $0 { failure = error } },
            receiveValue: { values.append($0) }
        )
        #expect(values == [1])
        #expect(failure == Failure())
        cancellable.cancel()
    }

    @Test("each subscriber runs the collector once and gets its own events")
    func createIsColdPerSubscriber() {
        var runs = 0
        let publisher: AnyPublisher<Int, Never> = .create { send in
            runs += 1
            send(.value(runs))
            send(.complete)
            return AnyCancellable {}
        }
        var first: [Int] = []
        var second: [Int] = []
        let a = publisher.sink { first.append($0) }
        let b = publisher.sink { second.append($0) }
        #expect(runs == 2)
        #expect(first == [1])
        #expect(second == [2])
        a.cancel()
        b.cancel()
    }

    @Test("a downstream that cancels early still cancels the collector")
    func createCancelsWhenDownstreamStopsEarly() {
        var cancelled = false
        let publisher: AnyPublisher<Int, Never> = .create { send in
            for n in 0..<5 { send(.value(n)) }
            return AnyCancellable { cancelled = true }
        }
        var values: [Int] = []
        let cancellable = publisher.prefix(2).sink { values.append($0) }
        #expect(values == [0, 1])
        #expect(cancelled)
        cancellable.cancel()
    }

    @Test("cancelling the subscription cancels the collector")
    func createCancels() {
        var cancelled = false
        let publisher: AnyPublisher<Int, Never> = .create { _ in
            AnyCancellable { cancelled = true }
        }
        let cancellable = publisher.sink { _ in }
        #expect(!cancelled)
        cancellable.cancel()
        #expect(cancelled)
    }

    // MARK: Demand

    @Test("values beyond demand are buffered and released, in order, as demand arrives")
    func createHonoursDemand() {
        let publisher: AnyPublisher<Int, Never> = .create { send in
            for n in 0..<6 { send(.value(n)) }
            send(.complete)
            return AnyCancellable {}
        }
        let recorder = DemandRecorder<Int, Never>(initialDemand: .max(1))
        publisher.subscribe(recorder)
        #expect(recorder.events == [.value(0)])
        recorder.request(.max(2))
        #expect(recorder.events == [.value(0), .value(1), .value(2)])
        recorder.request(.max(5))
        #expect(recorder.events == [0, 1, 2, 3, 4, 5].map { .value($0) } + [.finished])
    }

    @Test("demand a subscriber returns from receive(_:) counts")
    func createHonoursDemandReturnedFromReceive() {
        let publisher: AnyPublisher<Int, Never> = .create { send in
            for n in 0..<3 { send(.value(n)) }
            send(.complete)
            return AnyCancellable {}
        }
        let recorder = DemandRecorder<Int, Never>(initialDemand: .max(1), demandPerValue: .max(1))
        publisher.subscribe(recorder)
        #expect(recorder.events == [.value(0), .value(1), .value(2), .finished])
    }

    @Test("completion and failure wait for the buffered values before them")
    func createDeliversTerminationAfterBufferedValues() {
        let finishing: AnyPublisher<Int, Failure> = .create { send in
            send(.value(1))
            send(.value(2))
            send(.complete)
            send(.value(99))
            return AnyCancellable {}
        }
        let finished = DemandRecorder<Int, Failure>(initialDemand: .none)
        finishing.subscribe(finished)
        #expect(finished.events.isEmpty)
        finished.request(.max(1))
        #expect(finished.events == [.value(1)])
        finished.request(.max(1))
        #expect(finished.events == [.value(1), .value(2), .finished])

        let failing: AnyPublisher<Int, Failure> = .create { send in
            send(.value(1))
            send(.failure(Failure()))
            send(.complete)
            return AnyCancellable {}
        }
        let failed = DemandRecorder<Int, Failure>(initialDemand: .none)
        failing.subscribe(failed)
        #expect(failed.events.isEmpty)
        failed.request(.unlimited)
        #expect(failed.events == [.value(1), .failed])
    }

    @Test("cancelling mid-stream stops delivery and calls the collector's handler once")
    func createCancelsMidStream() {
        var send: ((ZEvent<Int, Never>) -> Void)?
        var handlerCalls = 0
        let publisher: AnyPublisher<Int, Never> = .create { emit in
            send = emit
            return AnyCancellable { handlerCalls += 1 }
        }
        let recorder = DemandRecorder<Int, Never>(initialDemand: .max(1))
        publisher.subscribe(recorder)
        send?(.value(1))
        send?(.value(2))
        #expect(recorder.events == [.value(1)])
        recorder.cancel()
        recorder.request(.unlimited)
        send?(.value(3))
        send?(.complete)
        recorder.cancel()
        #expect(recorder.events == [.value(1)])
        #expect(handlerCalls == 1)
    }

    @Test("completion calls the collector's handler once, and later events are dropped")
    func createCancelsCollectorOnCompletion() {
        var send: ((ZEvent<Int, Never>) -> Void)?
        var handlerCalls = 0
        let publisher: AnyPublisher<Int, Never> = .create { emit in
            send = emit
            return AnyCancellable { handlerCalls += 1 }
        }
        let recorder = DemandRecorder<Int, Never>(initialDemand: .unlimited)
        publisher.subscribe(recorder)
        send?(.value(1))
        send?(.complete)
        send?(.value(2))
        recorder.cancel()
        #expect(recorder.events == [.value(1), .finished])
        #expect(handlerCalls == 1)
    }

    @Test("a large buffered burst drains in order, across partial demand and later sends")
    func createDrainsLargeBurstInOrder() {
        var send: ((ZEvent<Int, Never>) -> Void)?
        let publisher: AnyPublisher<Int, Never> = .create { emit in
            send = emit
            return AnyCancellable {}
        }
        let recorder = DemandRecorder<Int, Never>(initialDemand: .none)
        publisher.subscribe(recorder)
        for n in 0..<50_000 { send?(.value(n)) }
        #expect(recorder.events.isEmpty)
        recorder.request(.max(30_000))
        #expect(recorder.events == (0..<30_000).map { .value($0) })
        for n in 50_000..<100_000 { send?(.value(n)) }
        send?(.complete)
        recorder.request(.max(1))
        #expect(recorder.events.count == 30_001)
        recorder.request(.unlimited)
        #expect(recorder.events == (0..<100_000).map { .value($0) } + [.finished])
    }

    @Test("an asynchronous collector is released by demand from another thread")
    func createHonoursDemandAcrossThreads() async {
        let sent = DispatchSemaphore(value: 0)
        let publisher: AnyPublisher<Int, Never> = .create { send in
            DispatchQueue(label: "collector").async {
                for n in 0..<100 { send(.value(n)) }
                send(.complete)
                sent.signal()
            }
            return AnyCancellable {}
        }
        let recorder = DemandRecorder<Int, Never>(initialDemand: .max(1))
        publisher.subscribe(recorder)
        await withCheckedContinuation { (done: CheckedContinuation<Void, Never>) in
            DispatchQueue.global().async {
                sent.wait()
                done.resume()
            }
        }
        #expect(recorder.events == [.value(0)])
        DispatchQueue.concurrentPerform(iterations: 99) { _ in recorder.request(.max(1)) }
        #expect(recorder.events == (0..<100).map { .value($0) } + [.finished])
    }
}

/// `create`'s subscription releases what it holds only after unlocking, so an object whose
/// cleanup sends to the same subscription cannot deadlock on its nonrecursive lock. Each
/// scenario runs on its own thread with a deadline: a regression fails the test instead of
/// hanging the suite (the stuck thread is abandoned).
@Suite("create releases what it holds outside its lock")
struct TimedDataReentrancyTests {

    @Test("cancelling releases buffered values outside the lock: an AnyCancellable output that sends on cancel")
    func cancelReleasesBufferedValues() {
        #expect(finishes {
            var subscription: Subscription?
            let publisher: AnyPublisher<AnyCancellable, Never> = .create { send in
                send(.value(AnyCancellable { send(.complete) }))
                return AnyCancellable {}
            }
            publisher.subscribe(AnySubscriber(
                receiveSubscription: { subscription = $0 },
                receiveValue: { _ in .none },
                receiveCompletion: { _ in }
            ))
            subscription?.cancel()
        })
    }

    @Test("cancelling releases a pending failure outside the lock")
    func cancelReleasesPendingFailure() {
        #expect(finishes {
            var subscription: Subscription?
            let publisher: AnyPublisher<Int, ReentrantFailure> = .create { send in
                send(.value(1))
                send(.failure(ReentrantFailure { send(.value(2)) }))
                return AnyCancellable {}
            }
            publisher.subscribe(AnySubscriber(
                receiveSubscription: { subscription = $0 },
                receiveValue: { _ in .none },
                receiveCompletion: { _ in }
            ))
            subscription?.cancel()
        })
    }

    @Test("cancelling releases the subscriber outside the lock")
    func cancelReleasesSubscriber() {
        #expect(finishes {
            var subscription: Subscription?
            var send: ((ZEvent<Int, Never>) -> Void)?
            let publisher: AnyPublisher<Int, Never> = .create { collectorSend in
                send = collectorSend
                return AnyCancellable {}
            }
            // Only the subscriber holds the token.
            publisher.subscribe(AnySubscriber(
                receiveSubscription: { subscription = $0 },
                receiveValue: { [token = OnDeinit { send?(.value(1)) }] _ in
                    withExtendedLifetime(token) { .none }
                },
                receiveCompletion: { _ in }
            ))
            subscription?.cancel()
        })
    }

    @Test("a delivered value the subscriber does not keep is released outside the lock")
    func deliveryReleasesValue() {
        var received = 0
        var finished = false
        #expect(finishes {
            let publisher: AnyPublisher<AnyCancellable, Never> = .create { send in
                send(.value(AnyCancellable { send(.complete) }))
                return AnyCancellable {}
            }
            publisher.subscribe(AnySubscriber(
                receiveSubscription: { $0.request(.unlimited) },
                receiveValue: { _ in received += 1; return .none },
                receiveCompletion: { _ in finished = true }
            ))
        })
        #expect(received == 1)
        #expect(finished)
    }

    @Test("a subscriber that cancels from receive(_:) is released outside the lock")
    func cancelFromReceiveReleasesSubscriber() {
        #expect(finishes {
            var send: ((ZEvent<Int, Never>) -> Void)?
            let publisher: AnyPublisher<Int, Never> = .create { collectorSend in
                send = collectorSend
                return AnyCancellable {}
            }
            var subscription: Subscription?
            // Only the subscriber holds the token.
            publisher.subscribe(AnySubscriber(
                receiveSubscription: { subscription = $0; $0.request(.unlimited) },
                receiveValue: { [token = OnDeinit { send?(.value(2)) }] _ in
                    withExtendedLifetime(token) { subscription?.cancel() }
                    subscription = nil
                    return .none
                },
                receiveCompletion: { _ in }
            ))
            send?(.value(1))
        })
    }
}

/// Whether `body`, run on a thread of its own, returns within `timeout`.
private func finishes(within timeout: TimeInterval = 5, _ body: @escaping () -> Void) -> Bool {
    let done = DispatchSemaphore(value: 0)
    Thread {
        body()
        done.signal()
    }.start()
    return done.wait(timeout: .now() + timeout) == .success
}

/// Runs `action` when it is released.
private final class OnDeinit {
    private let action: () -> Void
    init(_ action: @escaping () -> Void) { self.action = action }
    deinit { action() }
}

/// A failure whose release runs `action`.
private final class ReentrantFailure: Error {
    private let action: () -> Void
    init(_ action: @escaping () -> Void) { self.action = action }
    deinit { action() }
}

/// A subscriber that requests demand by hand and records what it receives.
private final class DemandRecorder<Input: Equatable, Failure: Error>: Subscriber, @unchecked Sendable {
    enum Event: Equatable {
        case value(Input)
        case finished
        case failed
    }

    private let lock = NSLock()
    private let initialDemand: Subscribers.Demand
    private let demandPerValue: Subscribers.Demand
    private var subscription: Subscription?
    private var recorded: [Event] = []

    init(initialDemand: Subscribers.Demand, demandPerValue: Subscribers.Demand = .none) {
        self.initialDemand = initialDemand
        self.demandPerValue = demandPerValue
    }

    var events: [Event] {
        lock.lock(); defer { lock.unlock() }
        return recorded
    }

    func request(_ demand: Subscribers.Demand) {
        lock.lock(); let subscription = self.subscription; lock.unlock()
        subscription?.request(demand)
    }

    func cancel() {
        lock.lock(); let subscription = self.subscription; lock.unlock()
        subscription?.cancel()
    }

    func receive(subscription: Subscription) {
        lock.lock(); self.subscription = subscription; lock.unlock()
        if initialDemand > .none { subscription.request(initialDemand) }
    }

    func receive(_ input: Input) -> Subscribers.Demand {
        lock.lock(); recorded.append(.value(input)); lock.unlock()
        return demandPerValue
    }

    func receive(completion: Subscribers.Completion<Failure>) {
        lock.lock()
        if case .finished = completion { recorded.append(.finished) } else { recorded.append(.failed) }
        lock.unlock()
    }
}
#endif
