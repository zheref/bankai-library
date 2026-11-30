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

struct TimedDataTests {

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
