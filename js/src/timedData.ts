/**
 * Timed data — TypeScript port of BankaiCore's `TimedData.swift` (`Int.secondsCounter`,
 * `TimeInterval.secondsCounter(continuingFrom:)`, `TimeInterval.countdown`, `Date.flow`).
 *
 * Each stream is an async generator, like `RepositoryFlow.snapshots()`: nothing runs until
 * the first `next()` (the first turn of a `for await`), and leaving the loop early — `break`,
 * `return` or an exception — cancels it. An `AbortSignal` cancels it even while the
 * consumer is waiting for the next value; the stream then ends quietly, without an error.
 *
 * Ticks follow Foundation's repeating `Timer`, which the Swift originals are built on: they
 * fall on a fixed one-second grid anchored at the first `next()`, so scheduling latency
 * does not accumulate. Nothing is buffered. A consumer that falls behind gets one overdue
 * tick as soon as it asks again, and the grid points it missed are skipped, not replayed —
 * so the counters count ticks delivered, not wall time. Use `dateFlow()` when the
 * wall-clock time matters.
 */

import { host } from "./runtime.js";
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

/** Resolves `true` after `delayMs`, or `false` as soon as `signal` aborts. */
function sleep(delayMs: number, scheduler: TimerScheduler, signal?: AbortSignalLike): Promise<boolean> {
  if (signal?.aborted) return Promise.resolve(false);
  if (delayMs <= 0) return Promise.resolve(true);
  return new Promise<boolean>((resolve) => {
    const onAbort = (): void => {
      cancel();
      resolve(false);
    };
    const cancel = scheduler.schedule(() => {
      signal?.removeEventListener("abort", onAbort);
      resolve(true);
    }, delayMs);
    signal?.addEventListener("abort", onAbort, { once: true });
  });
}

/** Yields the time of each tick on a one-second grid anchored at the first `next()`. */
async function* ticks(options: TimedDataOptions): AsyncGenerator<number, void, undefined> {
  const scheduler = options.scheduler ?? systemScheduler;
  const start = scheduler.now();
  let deadline = start + TICK_MS;
  while (true) {
    if (!(await sleep(deadline - scheduler.now(), scheduler, options.signal))) return;
    const fired = scheduler.now();
    // The next grid point after this tick. A late tick skips the points it overran; a
    // timer that fires a little early never yields the same grid point twice.
    const nextGridPoint = start + (Math.floor((fired - start) / TICK_MS) + 1) * TICK_MS;
    deadline = Math.max(deadline + TICK_MS, nextGridPoint);
    yield fired;
  }
}

async function* counter(
  count: number,
  from: Seconds,
  step: number,
  options: TimedDataOptions,
): AsyncGenerator<Seconds, void, undefined> {
  if (count === 0) return;
  let delivered = 0;
  for await (const _ of ticks(options)) {
    delivered += 1;
    yield from + step * delivered;
    if (delivered >= count) return;
  }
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
): AsyncGenerator<Seconds, void, undefined> {
  const count = tickCount(seconds, "secondsCounter");
  const from = options.continuingFrom ?? 0;
  if (!Number.isFinite(from)) {
    throw new RangeError(`secondsCounter needs a finite continuingFrom; got ${from}.`);
  }
  return counter(count, from, 1, options);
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
): AsyncGenerator<Seconds, void, undefined> {
  return counter(tickCount(seconds, "countdown"), seconds, -1, options);
}

/**
 * The time, once a second, without end: yields a `Date` (read from the scheduler's clock)
 * one second after the first `next()` and every second after that. Stop it by leaving the
 * loop or aborting `signal`.
 */
export async function* dateFlow(options: TimedDataOptions = {}): AsyncGenerator<Date, void, undefined> {
  for await (const fired of ticks(options)) yield new Date(fired);
}
