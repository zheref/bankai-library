/**
 * `createFlow` — builds an async generator from a callback-style producer. The TypeScript
 * counterpart of Kotlin BankaiUDF's `createFlow` (`rx/Convenience.kt`, over `callbackFlow`)
 * and Swift BankaiCore's `AnyPublisher.create` (`TimedData.swift`), both of which hand the
 * producer a function taking a `ZEvent` and expect a way to cancel it back.
 */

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
  /** Cancels the flow when aborted: buffered values are discarded and iteration ends quietly. */
  signal?: AbortSignalLike;
}

/**
 * Turns a push-based producer — an event listener, a socket, a callback API — into an
 * async generator.
 *
 * - **Lazy.** `collector` runs on the first `next()` (the first turn of a `for await`),
 *   once per generator; call `createFlow` again for another run.
 * - **Back-pressure.** A producer cannot be paused, so values wait in a buffer until the
 *   consumer asks for them (see `bufferSize`). Completion and failure are delivered after
 *   every buffered value; a failure is thrown from the iteration.
 * - **Cancellation.** The teardown runs exactly once, synchronously, as soon as the flow
 *   ends for any reason: the producer sends `complete` or `failure`, `collector` throws,
 *   the consumer leaves the loop, or `signal` aborts. A teardown returned after the
 *   producer already ended the flow runs as soon as `collector` returns. Every event sent
 *   after the end is dropped.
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
): AsyncGenerator<T, void, undefined> {
  const bufferSize = options.bufferSize ?? Number.POSITIVE_INFINITY;
  if (Number.isNaN(bufferSize) || bufferSize < 1 || (Number.isFinite(bufferSize) && !Number.isInteger(bufferSize))) {
    throw new RangeError(`createFlow needs a bufferSize that is a positive integer or Infinity; got ${bufferSize}.`);
  }
  return run(collector, bufferSize, options.signal);
}

async function* run<T>(
  collector: FlowCollector<T>,
  bufferSize: number,
  signal: AbortSignalLike | undefined,
): AsyncGenerator<T, void, undefined> {
  if (signal?.aborted) return;

  const buffer: T[] = [];
  let ended: { readonly failed: false } | { readonly failed: true; readonly error: unknown } | undefined;
  let teardown: (() => void) | undefined;
  let collectorReturned = false;
  let tornDown = false;
  let wake: (() => void) | undefined;

  const notify = (): void => {
    const resolve = wake;
    wake = undefined;
    resolve?.();
  };

  const release = (): void => {
    signal?.removeEventListener("abort", onAbort);
    if (tornDown || !collectorReturned) return;
    tornDown = true;
    teardown?.();
  };

  const end = (how: NonNullable<typeof ended>): void => {
    ended = how;
    notify();
    release();
  };

  const send: FlowEmitter<T> = (event) => {
    if (ended) return false;
    switch (event.type) {
      case "value":
        if (buffer.length >= bufferSize) return false;
        buffer.push(event.value);
        notify();
        return true;
      case "complete":
        end({ failed: false });
        return true;
      case "failure":
        end({ failed: true, error: event.error });
        return true;
    }
  };

  function onAbort(): void {
    if (ended) return;
    buffer.length = 0;
    end({ failed: false });
  }

  signal?.addEventListener("abort", onAbort, { once: true });
  try {
    const stop = collector(send);
    if (typeof stop === "function") teardown = stop;
  } catch (error) {
    if (!ended) ended = { failed: true, error };
  }
  collectorReturned = true;
  if (ended) release();

  try {
    while (true) {
      if (buffer.length > 0) {
        yield buffer.shift() as T;
        continue;
      }
      if (ended) {
        if (ended.failed) throw ended.error;
        return;
      }
      await new Promise<void>((resolve) => {
        wake = resolve;
      });
    }
  } finally {
    // The consumer left (or the flow ended): stop the producer and drop late events.
    ended ??= { failed: false };
    release();
  }
}
