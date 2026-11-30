//
//  TimedData.swift
//  
//
//  Created by Sergio Daniel on 13/08/24.
//

import Foundation
import Combine

// Closure Based: Promise
// RX Based: Future
// Concurrency Based: Task

public enum ZEvent<T, E> {
    case value(T)
    case failure(E)
    case complete
}

// Void to void ONCE
public typealias ZBlock = (Error?) -> Void
public typealias ZTask = AnyPublisher<Void, Error>
public typealias ZJob = () async throws -> Void

// Void to 1 value
public typealias ZPromised<T, E: Error> = Future<T, E>
public typealias ZFuture<T> = () async throws -> T

// Void to 1..* values
public typealias ZYielderOf<T, E: Error> = ((Result<T, E>) -> Void) -> Void

// Void to * values
public typealias FlowOf<T, E: Error> = AnyPublisher<T, E>
public typealias SubjectOf<T, E: Error> = PassthroughSubject<T, E>
public typealias StreamOf<T, E: Error> = AsyncThrowingStream<T, E>

extension PassthroughSubject {
    func eraseToAnySubscriber() -> AnySubscriber<Output, Failure> {
        return AnySubscriber(self)
    }
}

extension AnyPublisher {
    /// A publisher whose events come from `collector`, run once per subscriber.
    ///
    /// The collector starts only once the subscriber is attached and has requested
    /// demand, so events it sends synchronously are delivered. Cancelling the
    /// subscription cancels the `AnyCancellable` the collector returned.
    public static func create<T, E: Error>(_ collector: @escaping ((ZEvent<T, E>) -> Void) -> AnyCancellable) -> AnyPublisher<T, E> {
        CollectorPublisher(collector: collector).eraseToAnyPublisher()
    }
    
    static func create2<T, E: Error>(_ collector: @escaping ((ZEvent<T, E>) -> Void) -> AnyCancellable) -> AnyPublisher<T, E> {
        let subject = PassthroughSubject<T, E>()
        
        let cancellable = collector { result in
            switch result {
            case .value(let val):
                subject.send(val)
            case .complete:
                subject.send(completion: .finished)
            case .failure(let error):
                subject.send(completion: .failure(error))
            }
        }
        
        return subject
            .handleEvents(receiveCancel: {
                cancellable.cancel()
            })
            .eraseToAnyPublisher()
    }
}

/// Backs `AnyPublisher.create`: attaches the subscriber to a fresh subject first, then
/// runs the collector, so nothing the collector sends synchronously is dropped.
private struct CollectorPublisher<Output, Failure: Error>: Publisher {
    let collector: ((ZEvent<Output, Failure>) -> Void) -> AnyCancellable

    func receive<S: Subscriber>(subscriber: S) where S.Input == Output, S.Failure == Failure {
        let subject = PassthroughSubject<Output, Failure>()
        let cancellation = CollectorCancellation()
        subject
            .handleEvents(receiveCancel: { cancellation.cancel() })
            .receive(subscriber: subscriber)
        cancellation.attach(collector { event in
            switch event {
            case .value(let value):
                subject.send(value)
            case .complete:
                subject.send(completion: .finished)
            case .failure(let error):
                subject.send(completion: .failure(error))
            }
        })
    }
}

/// Holds a collector's cancellable, which only exists once the collector returns. A
/// cancel that arrives first (a downstream that stops early) is applied on attach.
/// Combine may cancel from any thread, hence the lock.
private final class CollectorCancellation {
    private let lock = NSLock()
    private var cancellable: AnyCancellable?
    private var isCancelled = false

    func attach(_ cancellable: AnyCancellable) {
        lock.lock()
        let cancelNow = isCancelled
        if !cancelNow { self.cancellable = cancellable }
        lock.unlock()
        if cancelNow { cancellable.cancel() }
    }

    func cancel() {
        lock.lock()
        isCancelled = true
        let pending = cancellable
        cancellable = nil
        lock.unlock()
        pending?.cancel()
    }
}

let testPublisher: AnyPublisher<Int, Error> = .create { send in
    for n in 0..<7 {
        send(.value(n))
    }
    
    send(.complete)
    
    return AnyCancellable {}
}

extension Int {
    // TO TEST
    public func secondsCounter(on loop: RunLoop = .main) -> AnyPublisher<Int, Never> {
        Timer
            .publish(every: 1.0, on: loop, in: .common)
            .autoconnect()
            .map { _ in return Date() }
            .scan(0) { seconds, _ in seconds + 1 }
            .prefix(self)
            .eraseToAnyPublisher()
    }
}

extension Date {
    public static func flow(on loop: RunLoop = .main) -> AnyPublisher<Date, Never> {
        Timer
            .publish(every: 1.0, on: loop, in: .common)
            .autoconnect()
            .map { _ in return Date() }
            .eraseToAnyPublisher()
    }
}

extension TimeInterval {
    public func secondsCounter(on loop: RunLoop = .main, contiuingFrom secondsSoFar: TimeInterval = 0.0) -> AnyPublisher<TimeInterval, Never> {
        Timer
            .publish(every: 1.0, on: loop, in: .common)
            .autoconnect()
            .map { _ in return Date() }
            .scan(secondsSoFar) { seconds, _ in seconds + 1 }
            .prefix(Int(self))
            .eraseToAnyPublisher()
    }
    
    public func countdown(on loop: RunLoop = .main) -> AnyPublisher<TimeInterval, Never> {
        Timer
            .publish(every: 1.0, on: loop, in: .common)
            .autoconnect()
            .map { _ in return Date() }
            .scan(self) { seconds, _ in seconds - 1 }
            .prefix(Int(self))
            .eraseToAnyPublisher()
    }
}
