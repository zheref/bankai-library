/**
 * The async iterator behind `createFlow` and the timed-data streams. Internal, apart from
 * the `CancellableAsyncIterator` type.
 *
 * An async generator cannot be stopped while it waits: its `return()` queues behind the
 * pending `next()`, so a producer that never sends again leaves both hanging and its
 * teardown never runs. This iterator is written by hand so that `return()` and `throw()`
 * end the stream at once, whatever is pending.
 */

import { host } from "./runtime.js";
import type { AbortSignalLike } from "./timedData.js";

/**
 * A single-use async iterator — what `createFlow`, `secondsCounter`, `countdown` and
 * `dateFlow` return — that a consumer can stop at any time, even while a `next()` is
 * pending. Use it with `for await`, or drive it by hand:
 *
 * - `next()` calls may overlap; they settle in the order they were made.
 * - `return()` ends the stream at once: every pending `next()` settles with
 *   `{ done: true }`, buffered values are discarded, the producer is stopped (its
 *   teardown runs, or its timer is cancelled) and the promise resolves `{ done: true }`.
 * - `throw(error)` does the same, then rejects with `error`. Its declared result is what
 *   `for await` requires of a `throw()`; the promise never resolves.
 *
 * Once ended, `next()` resolves `{ done: true }`. It is its own async iterable, so a
 * second `for await` over the same iterator ends at once.
 */
export interface CancellableAsyncIterator<T> extends AsyncIterator<T, void, undefined> {
  next(): Promise<IteratorResult<T, void>>;
  return(): Promise<IteratorReturnResult<void>>;
  throw(error?: unknown): Promise<IteratorReturnResult<void>>;
  [Symbol.asyncIterator](): CancellableAsyncIterator<T>;
}

/** Where a producer pushes. Each method returns `false` when the event was dropped. */
export interface StreamSink<T> {
  /** Delivers a value; dropped once the stream ended, or while a bounded buffer is full. */
  value(value: T): boolean;
  /** Ends the stream after the buffered values. */
  complete(): boolean;
  /** Fails the stream after the buffered values: the next `next()` rejects with `error`. */
  fail(error: unknown): boolean;
}

/** What a started producer hands back. Both hooks are optional. */
export interface StreamProducer {
  /** A consumer waits and nothing is buffered. Called once per waiting `next()`. */
  demand?(): void;
  /**
   * The stream ended, for any reason. Called once, synchronously. If it throws, the error
   * is re-thrown asynchronously (reported as uncaught) and the stream still ends.
   */
  close?(): void;
}

export interface StreamOptions {
  /** How many values may wait for the consumer. Defaults to `Infinity`. */
  bufferSize?: number;
  /**
   * Ends the stream quietly when aborted, discarding buffered values and a queued failure —
   * also after the producer ended. Its listener is removed once nothing is left to deliver.
   */
  signal?: AbortSignalLike | undefined;
}

type Ending = { readonly failed: false } | { readonly failed: true; readonly error: unknown };

interface Waiter<T> {
  resolve(result: IteratorResult<T, void>): void;
  reject(error: unknown): void;
}

const finished = (): IteratorReturnResult<void> => ({ done: true, value: undefined });

/**
 * Reports an error nobody can be handed synchronously — a producer's teardown that throws,
 * or a producer that throws after the stream ended — by re-throwing it from a microtask, so
 * the host reports it as uncaught. The same convention as `RepositoryFlow`'s handlers.
 */
const rethrowAsync = (error: unknown): void => {
  host.queueMicrotask(() => {
    throw error;
  });
};

/**
 * Builds a stream whose producer starts on the first `next()`. `start` receives the sink
 * and returns the producer's hooks. A `start` that throws fails the stream; one that throws
 * after it already ended the stream has its error re-thrown asynchronously instead.
 */
export function createStream<T>(
  start: (sink: StreamSink<T>) => StreamProducer | void,
  options: StreamOptions = {},
): CancellableAsyncIterator<T> {
  const bufferSize = options.bufferSize ?? Number.POSITIVE_INFINITY;
  const signal = options.signal;
  const buffer: T[] = [];
  // Invariant: requests wait only while the buffer is empty, except while the producer is
  // starting (values sent then are buffered and flushed in request order afterwards).
  const waiters: Waiter<T>[] = [];
  let started = false;
  let starting = false;
  let closed = false;
  let ending: Ending | undefined;
  let producer: StreamProducer | undefined;
  let listening = false;

  const release = (): void => {
    if (!listening) return;
    listening = false;
    signal?.removeEventListener("abort", onAbort);
  };

  /**
   * The abort listener outlives the producer while anything remains to deliver — buffered
   * values or a failure — so an abort still discards them. Once the stream has ended and
   * only `{ done: true }` is left, an abort could change nothing, and the listener goes.
   */
  const releaseIfSpent = (): void => {
    if (ending && !ending.failed && buffer.length === 0) release();
  };

  /** Stops the producer: runs its teardown, once. The abort listener is `release`'s. */
  const close = (): void => {
    // A producer that ends the stream while it is still starting is closed as soon as
    // `start` returns, once its hooks are known.
    if (closed || starting) return;
    closed = true;
    try {
      producer?.close?.();
    } catch (error) {
      // Never into the producer's `send`, the abort dispatch or the consumer's `return()`.
      rethrowAsync(error);
    }
  };

  /** Settles one request with the ending: a failure is delivered once, then `done`. */
  const deliverEnding = (waiter: Waiter<T>): void => {
    if (ending?.failed) {
      const { error } = ending;
      ending = { failed: false };
      waiter.reject(error);
      releaseIfSpent();
    } else {
      waiter.resolve(finished());
    }
  };

  /** Hands buffered values to waiting requests, oldest value to oldest request. */
  const flush = (): void => {
    while (waiters.length > 0 && buffer.length > 0) {
      (waiters.shift() as Waiter<T>).resolve({ done: false, value: buffer.shift() as T });
    }
  };

  const end = (how: Ending): boolean => {
    if (ending) return false;
    ending = how;
    // Values buffered while the producer was starting still come before the ending.
    flush();
    for (const waiter of waiters.splice(0)) deliverEnding(waiter);
    close();
    releaseIfSpent();
    return true;
  };

  const demand = (): void => {
    if (!ending && !starting) producer?.demand?.();
  };

  const sink: StreamSink<T> = {
    value(value) {
      if (ending) return false;
      // While the producer is starting, values go through the buffer (and its bound), and
      // are handed out in request order once `start` returns.
      const waiter = starting ? undefined : waiters.shift();
      if (waiter) {
        waiter.resolve({ done: false, value });
        if (waiters.length > 0) demand();
        return true;
      }
      if (buffer.length >= bufferSize) return false;
      buffer.push(value);
      return true;
    },
    complete: () => end({ failed: false }),
    fail: (error) => end({ failed: true, error }),
  };

  /**
   * The consumer leaves, or the signal aborts: end quietly, whatever was buffered or still
   * to be delivered — after the producer ended too.
   */
  const leave = (): void => {
    started = true;
    buffer.length = 0;
    if (ending?.failed) ending = { failed: false };
    if (!end({ failed: false })) close();
    release();
  };

  function onAbort(): void {
    leave();
  }

  const begin = (): void => {
    started = true;
    if (signal) {
      signal.addEventListener("abort", onAbort, { once: true });
      listening = true;
    }
    starting = true;
    try {
      producer = start(sink) ?? undefined;
    } catch (error) {
      if (!end({ failed: true, error })) rethrowAsync(error);
    } finally {
      starting = false;
    }
    if (ending) close();
  };

  const iterator: CancellableAsyncIterator<T> = {
    next() {
      // An aborted signal ends the stream before anything else is served — the producer is
      // never started, and nothing buffered or queued is delivered — even when the abort
      // listener has not run yet (another listener on the signal may call next() first).
      if (signal?.aborted) leave();
      if (waiters.length === 0 && buffer.length > 0) {
        const value = buffer.shift() as T;
        releaseIfSpent();
        return Promise.resolve({ done: false, value });
      }
      return new Promise<IteratorResult<T, void>>((resolve, reject) => {
        const waiter: Waiter<T> = { resolve, reject };
        if (ending) {
          deliverEnding(waiter);
          return;
        }
        // Queue before starting: a next() made from inside the producer's start then
        // waits behind this one, so requests settle in the order they were made.
        waiters.push(waiter);
        if (!started) begin();
        if (!starting) flush();
        if (waiters.includes(waiter)) demand();
      });
    },
    return() {
      leave();
      return Promise.resolve(finished());
    },
    throw(error?: unknown) {
      leave();
      return Promise.reject(error);
    },
    [Symbol.asyncIterator]() {
      return iterator;
    },
  };
  return iterator;
}
