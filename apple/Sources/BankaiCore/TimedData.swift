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
    /// The collector starts once the subscriber is attached, and may call `send`
    /// synchronously or later, from any thread. Values are buffered and released strictly
    /// by the subscriber's demand, in order; a completion or failure is delivered after
    /// the values sent before it, and anything sent after it is dropped. The buffer is
    /// unbounded: a collector that outpaces demand grows memory until the subscriber
    /// requests more or cancels. The
    /// `AnyCancellable` the collector returns is cancelled exactly once: when the
    /// subscription is cancelled or once the completion has been delivered. After a
    /// cancel made on the thread that is delivering, or from inside the subscriber's
    /// `receive`, nothing more reaches the subscriber. A cancel from another thread
    /// cannot stop a delivery already under way, so that one value or completion may
    /// still arrive, as with Combine's own publishers; nothing follows it.
    public static func create<T, E: Error>(_ collector: @escaping (_ send: @escaping (ZEvent<T, E>) -> Void) -> AnyCancellable) -> AnyPublisher<T, E> {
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

/// Backs `AnyPublisher.create`: hands each subscriber its own ``CollectorSubscription``,
/// then starts the collector.
private struct CollectorPublisher<Output, Failure: Error>: Publisher {
    let collector: (@escaping (ZEvent<Output, Failure>) -> Void) -> AnyCancellable

    func receive<S: Subscriber>(subscriber: S) where S.Input == Output, S.Failure == Failure {
        let subscription = CollectorSubscription(subscriber: subscriber)
        subscriber.receive(subscription: subscription)
        subscription.start(collector)
    }
}

/// Buffers a collector's events and releases them by demand.
///
/// Every piece of mutable state is guarded by `lock`, which is never held while calling
/// out (to the subscriber or to the collector's cancellable), so a subscriber may request
/// more demand or cancel from inside `receive(_:)`. Nor is it held while releasing
/// anything the caller supplied (the subscriber, a buffered or delivered value, a pending
/// failure, the collector's cancellable): a region under the lock only moves those into
/// locals, released after it unlocks, because their cleanup may send to or cancel this
/// same subscription. `isDelivering` makes one caller at a time drain the buffer; a
/// caller that finds a drain running leaves its work to it.
private final class CollectorSubscription<Downstream: Subscriber>: Subscription, @unchecked Sendable {
    private let lock = NSLock()
    private var downstream: Downstream?
    private var demand: Subscribers.Demand = .none
    private var buffer = FIFOBuffer<Downstream.Input>()
    private var completion: Subscribers.Completion<Downstream.Failure>?
    private var isDelivering = false
    private var hasStarted = false
    /// Set by a cancel or once the completion is accepted: later events are dropped.
    private var isTerminated = false
    private var collectorCancellable: AnyCancellable?

    init(subscriber: Downstream) {
        self.downstream = subscriber
    }

    /// Runs the collector, once. A termination that happens before the collector returns
    /// (a synchronous completion, or a downstream that cancels early) cancels its
    /// cancellable as soon as it exists.
    func start(_ collector: (@escaping (ZEvent<Downstream.Input, Downstream.Failure>) -> Void) -> AnyCancellable) {
        lock.lock()
        guard !hasStarted, downstream != nil else {
            lock.unlock()
            return
        }
        hasStarted = true
        lock.unlock()

        let cancellable = collector { [weak self] event in self?.receive(event) }

        lock.lock()
        let cancelNow = downstream == nil
        if !cancelNow { collectorCancellable = cancellable }
        lock.unlock()
        if cancelNow { cancellable.cancel() }
    }

    func request(_ demand: Subscribers.Demand) {
        lock.lock()
        self.demand += demand
        lock.unlock()
        drain()
    }

    func cancel() {
        lock.lock()
        guard downstream != nil else {
            lock.unlock()
            return
        }
        isTerminated = true
        let detached = (
            downstream: downstream.take(),
            buffer: buffer.takeAll(),
            completion: completion.take(),
            cancellable: collectorCancellable.take()
        )
        lock.unlock()
        detached.cancellable?.cancel()
        // Released here, after unlocking: their cleanup may reenter this subscription.
        withExtendedLifetime(detached) {}
    }

    private func receive(_ event: ZEvent<Downstream.Input, Downstream.Failure>) {
        lock.lock()
        guard !isTerminated else {
            lock.unlock()
            return
        }
        switch event {
        case .value(let value):
            buffer.append(value)
        case .complete:
            isTerminated = true
            completion = .finished
        case .failure(let error):
            isTerminated = true
            completion = .failure(error)
        }
        lock.unlock()
        drain()
    }

    /// What `drain` does next, decided under the lock and carried out after unlocking.
    private enum Step {
        case deliver(Downstream, Downstream.Input)
        case complete(Downstream, Subscribers.Completion<Downstream.Failure>, AnyCancellable?)
        case stop
    }

    private func drain() {
        lock.lock()
        guard !isDelivering else {
            lock.unlock()
            return
        }
        isDelivering = true
        lock.unlock()

        var more = Subscribers.Demand.none
        while true {
            // `step` holds the subscriber and the value; scoped to this block, they are
            // released before the lock is taken again.
            do {
                lock.lock()
                demand += more
                let step = nextStep()
                lock.unlock()

                switch step {
                case .deliver(let downstream, let value):
                    more = downstream.receive(value)
                case .complete(let downstream, let completion, let cancellable):
                    downstream.receive(completion: completion)
                    cancellable?.cancel()
                    return
                case .stop:
                    return
                }
            }
        }
    }

    /// Takes the next step off the state. Call with `lock` held; it clears `isDelivering`
    /// when the drain ends. It only moves objects out, so nothing is released here.
    private func nextStep() -> Step {
        guard let downstream else {
            isDelivering = false
            return .stop
        }
        if demand > .none, let value = buffer.popFirst() {
            demand -= 1
            return .deliver(downstream, value)
        }
        if buffer.isEmpty, let completion = completion.take() {
            self.downstream = nil
            isDelivering = false
            return .complete(downstream, completion, collectorCancellable.take())
        }
        isDelivering = false
        return .stop
    }
}

private extension Optional {
    /// Returns the value and leaves `nil` behind, without releasing it.
    mutating func take() -> Wrapped? {
        defer { self = nil }
        return self
    }
}

/// A first-in, first-out queue with O(1) amortised `append` and `popFirst`.
///
/// A popped slot is cleared at once, so a delivered value is not retained; the consumed
/// prefix is compacted away once it is at least half the storage. Not thread-safe:
/// ``CollectorSubscription`` guards it with its lock.
private struct FIFOBuffer<Element> {
    private var storage: [Element?] = []
    private var head = 0

    var isEmpty: Bool { head == storage.count }

    mutating func append(_ element: Element) {
        storage.append(element)
    }

    mutating func popFirst() -> Element? {
        guard head < storage.count else { return nil }
        let element = storage[head]
        storage[head] = nil
        head += 1
        if head == storage.count {
            storage.removeAll(keepingCapacity: storage.count <= 1024)
            head = 0
        } else if head >= 1024, head * 2 >= storage.count {
            storage.removeFirst(head)
            head = 0
        }
        return element
    }

    /// Returns the queue and leaves an empty one behind, so its elements are released
    /// wherever the caller drops the result.
    mutating func takeAll() -> FIFOBuffer {
        defer { self = FIFOBuffer() }
        return self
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
