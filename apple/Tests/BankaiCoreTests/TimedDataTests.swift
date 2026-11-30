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
}
#endif
