/**
 * `createFlow` — builds an async iterator from a callback-style producer. The TypeScript
 * counterpart of Kotlin BankaiUDF's `createFlow` (`rx/Convenience.kt`, over `callbackFlow`)
 * and Swift BankaiCore's `AnyPublisher.create` (`TimedData.swift`), both of which hand the
 * producer a function taking a `ZEvent` and expect a way to cancel it back.
 */

import { type CancellableAsyncIterator, createStream } from "./stream.js";
import type { AbortSignalLike } from "./timedData.js";

/** What a producer sends: a value, completion, or failure. Swift/Kotlin `ZEvent`. */
export type FlowEvent<T> =
  | { readonly type: "value"; readonly value: T }
  | { readonly type: "complete" }
  | { readonly type: "failure"; readonly error: unknown };

/**
 * Sends one event into a flow. Returns `true` if the flow accepted it, `false` if it was
 * dropped: the flow has already ended (completed, failed, cancelled or aborted), or a
 * value arrived while a bounded buffer was full.
 */
export type FlowEmitter<T> = (event: FlowEvent<T>) => boolean;

/**
 * Starts producing into `send` and returns how to stop: a teardown function, or nothing
 * when there is nothing to stop.
 */
export type FlowCollector<T> = (send: FlowEmitter<T>) => (() => void) | void;

export interface CreateFlowOptions {
  /**
   * How many values may wait for the consumer. Defaults to `Infinity`: nothing is lost,
   * and memory grows while the consumer lags. With a bound, a value sent while the buffer
   * is full is dropped and `send` returns `false` — what Kotlin's `trySend` does on a full
   * `callbackFlow` channel.
   */
  bufferSize?: number;
  /**
   * Cancels the flow when aborted: buffered values are discarded and iteration ends quietly
   * — also after the producer completed or failed, when the values it sent and its failure
   * are still waiting for the consumer. The flow stops listening once nothing is left to
   * deliver, or the consumer leaves.
   */
  signal?: AbortSignalLike;
}

/**
 * Turns a push-based producer — an event listener, a socket, a callback API — into a
 * single-use `CancellableAsyncIterator`.
 *
 * - **Lazy.** `collector` runs on the first `next()` (the first turn of a `for await`),
 *   once per iterator; call `createFlow` again for another run.
 * - **Back-pressure.** A producer cannot be paused, so values wait in a buffer until the
 *   consumer asks for them (see `bufferSize`). Completion and failure are delivered after
 *   every buffered value; a failure is thrown from the iteration.
 * - **Cancellation.** The teardown runs exactly once, synchronously, as soon as the flow
 *   ends for any reason: the producer sends `complete` or `failure`, `collector` throws,
 *   the consumer leaves the loop or calls `return()` / `throw()`, or `signal` aborts.
 *   `return()` and `throw()` take effect at once, even while a `next()` waits on a silent
 *   producer: that `next()` settles with `{ done: true }`. A teardown returned after the
 *   producer already ended the flow runs as soon as `collector` returns. Every event sent
 *   after the end is dropped. An abort after the producer ended still discards what it
 *   left buffered, a failure included, and the next `next()` settles with `{ done: true }`.
 * - **Errors.** A `collector` that throws before the flow ended fails the flow: the error
 *   is thrown from the iteration after the values already buffered. A `collector` that
 *   throws after it already sent `complete` or `failure` leaves that ending as it was
 *   delivered. A teardown that throws never throws into the producer's `send`, the abort
 *   dispatch or the consumer's `return()`, and the flow still ends. Either error is
 *   re-thrown asynchronously, so the host reports it as uncaught — as `RepositoryFlow`
 *   does with a handler that throws.
 *
 * ```ts
 * const clicks = createFlow<MouseEvent>((send) => {
 *   const listener = (event: MouseEvent) => send({ type: "value", value: event });
 *   button.addEventListener("click", listener);
 *   return () => button.removeEventListener("click", listener);
 * });
 * for await (const click of clicks) { … } // `break` removes the listener
 * ```
 */
export function createFlow<T>(
  collector: FlowCollector<T>,
  options: CreateFlowOptions = {},
): CancellableAsyncIterator<T> {
  const bufferSize = options.bufferSize ?? Number.POSITIVE_INFINITY;
  if (Number.isNaN(bufferSize) || bufferSize < 1 || (Number.isFinite(bufferSize) && !Number.isInteger(bufferSize))) {
    throw new RangeError(`createFlow needs a bufferSize that is a positive integer or Infinity; got ${bufferSize}.`);
  }
  return createStream<T>(
    (sink) => {
      const send: FlowEmitter<T> = (event) => {
        switch (event.type) {
          case "value":
            return sink.value(event.value);
          case "complete":
            return sink.complete();
          case "failure":
            return sink.fail(event.error);
        }
      };
      const teardown = collector(send);
      return typeof teardown === "function" ? { close: () => teardown() } : undefined;
    },
    { bufferSize, signal: options.signal },
  );
}
