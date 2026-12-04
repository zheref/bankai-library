/**
 * Timed data — TypeScript port of BankaiCore's `TimedData.swift` (`Int.secondsCounter`,
 * `TimeInterval.secondsCounter(continuingFrom:)`, `TimeInterval.countdown`, `Date.flow`).
 *
 * Each stream is a single-use `CancellableAsyncIterator`: nothing runs until the first
 * `next()` (the first turn of a `for await`), and leaving the loop early — `break`, `return`
 * or an exception — cancels it, as does calling `return()` or `throw()` by hand. Both, and
 * an `AbortSignal`, take effect even while the consumer is waiting for the next value: the
 * armed timer is cancelled at once and the waiting `next()` settles with `{ done: true }`.
 *
 * Ticks follow Foundation's repeating `Timer`, which the Swift originals are built on: they
 * fall on a fixed one-second grid anchored at the first `next()`, so scheduling latency
 * does not accumulate. Nothing is buffered. A consumer that falls behind gets one overdue
 * tick as soon as it asks again, and the grid points it missed are skipped, not replayed —
 * so the counters count ticks delivered, not wall time. Use `dateFlow()` when the
 * wall-clock time matters.
 */

import { host } from "./runtime.js";
import { type CancellableAsyncIterator, createStream } from "./stream.js";
import type { Seconds } from "./time.js";

/**
 * The part of an `AbortSignal` the streams use. Typed structurally so the package's
 * typings need neither the DOM lib nor `@types/node`; any real `AbortSignal` fits.
 */
export interface AbortSignalLike {
  readonly aborted: boolean;
  addEventListener(type: "abort", listener: () => void, options?: { once?: boolean }): void;
  removeEventListener(type: "abort", listener: () => void): void;
}

/**
 * Where the timed streams read the time and arm their timers. Inject one to make them
 * deterministic in tests, or to drive them from something other than `setTimeout`.
 */
export interface TimerScheduler {
  /** The current time, in milliseconds since the epoch. */
  now(): number;
  /** Calls `callback` once, `delayMs` milliseconds from now. Returns a function that cancels it. */
  schedule(callback: () => void, delayMs: number): () => void;
}

/**
 * The default scheduler: `Date.now()` and `setTimeout`. Both are looked up when called, so
 * fake timers installed after import (`vi.useFakeTimers()`) are honoured.
 */
export const systemScheduler: TimerScheduler = {
  now: () => Date.now(),
  schedule: (callback, delayMs) => {
    const handle = host.setTimeout(callback, delayMs);
    return () => host.clearTimeout(handle);
  },
};

export interface TimedDataOptions {
  /** Defaults to `systemScheduler`. */
  scheduler?: TimerScheduler;
  /** Ends the stream, quietly, when aborted — including while a `next()` is pending. */
  signal?: AbortSignalLike;
}

export interface SecondsCounterOptions extends TimedDataOptions {
  /** The value the count starts from; the first value is this plus one. Defaults to `0`. */
  continuingFrom?: Seconds;
}

const TICK_MS = 1000;

/**
 * A stream that delivers `valueAt(time, n)` for the `n`-th tick, `limit` times, on a
 * one-second grid anchored at the first `next()`, and ends with the last tick. A timer is
 * armed only while a `next()` waits, and cancelled as soon as the stream ends.
 */
function ticking<T>(
  limit: number,
  valueAt: (fired: number, delivered: number) => T,
  options: TimedDataOptions,
): CancellableAsyncIterator<T> {
  const scheduler = options.scheduler ?? systemScheduler;
  return createStream<T>(
    (sink) => {
      const start = scheduler.now();
      let deadline = start + TICK_MS;
      let delivered = 0;
      let cancel: (() => void) | undefined;

      const fire = (): void => {
        cancel = undefined;
        const fired = scheduler.now();
        // The next grid point after this tick. A late tick skips the points it overran; a
        // timer that fires a little early never yields the same grid point twice.
        const nextGridPoint = start + (Math.floor((fired - start) / TICK_MS) + 1) * TICK_MS;
        deadline = Math.max(deadline + TICK_MS, nextGridPoint);
        delivered += 1;
        sink.value(valueAt(fired, delivered));
        // A finite stream ends with its last tick, not on the request after it: a consumer
        // that reads exactly `limit` values leaves no abort listener behind.
        if (delivered >= limit) sink.complete();
      };

      return {
        demand() {
          if (cancel) return;
          // Only a stream with no ticks at all (`limit` 0) gets here having delivered them all.
          if (delivered >= limit) {
            sink.complete();
            return;
          }
          const delayMs = deadline - scheduler.now();
          if (delayMs <= 0) {
            fire();
            return;
          }
          // A scheduler may call back before schedule() returns (test doubles often do):
          // the canceller of a timer that has already fired must not look like a pending one.
          let fired = false;
          const stop = scheduler.schedule(() => {
            fired = true;
            fire();
          }, delayMs);
          if (!fired) cancel = stop;
        },
        close() {
          const armed = cancel;
          cancel = undefined;
          armed?.();
        },
      };
    },
    { signal: options.signal },
  );
}

function tickCount(seconds: Seconds, name: string): number {
  if (!Number.isFinite(seconds) || seconds < 0) {
    throw new RangeError(`${name} needs a finite, non-negative number of seconds; got ${seconds}.`);
  }
  return Math.trunc(seconds);
}

/**
 * Counts seconds: once a second, yields `continuingFrom + 1`, `continuingFrom + 2`, … up
 * to `continuingFrom + trunc(seconds)`, then ends. The first value arrives one second after
 * the first `next()`; `secondsCounter(0)` ends at once. Throws a `RangeError` for a negative
 * or non-finite `seconds`.
 *
 * ```ts
 * for await (const elapsed of secondsCounter(3)) console.log(elapsed); // 1, 2, 3
 * ```
 */
export function secondsCounter(
  seconds: Seconds,
  options: SecondsCounterOptions = {},
): CancellableAsyncIterator<Seconds> {
  const count = tickCount(seconds, "secondsCounter");
  const from = options.continuingFrom ?? 0;
  if (!Number.isFinite(from)) {
    throw new RangeError(`secondsCounter needs a finite continuingFrom; got ${from}.`);
  }
  return ticking(count, (_, delivered) => from + delivered, options);
}

/**
 * Counts down: once a second, yields the seconds left — `seconds - 1`, `seconds - 2`, …
 * down to `seconds - trunc(seconds)` (so `0` for a whole number), then ends. The starting
 * value itself is not yielded, as in the Swift original. Throws a `RangeError` for a
 * negative or non-finite `seconds`.
 *
 * ```ts
 * for await (const left of countdown(3)) console.log(left); // 2, 1, 0
 * ```
 */
export function countdown(
  seconds: Seconds,
  options: TimedDataOptions = {},
): CancellableAsyncIterator<Seconds> {
  return ticking(tickCount(seconds, "countdown"), (_, delivered) => seconds - delivered, options);
}

/**
 * The time, once a second, without end: yields a `Date` (read from the scheduler's clock)
 * one second after the first `next()` and every second after that. Stop it by leaving the
 * loop, calling `return()`, or aborting `signal`.
 */
export function dateFlow(options: TimedDataOptions = {}): CancellableAsyncIterator<Date> {
  return ticking(Number.POSITIVE_INFINITY, (fired) => new Date(fired), options);
}
