import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  type AbortSignalLike,
  type CancellableAsyncIterator,
  type TimedDataOptions,
  type TimerScheduler,
  countdown,
  dateFlow,
  secondsCounter,
  systemScheduler,
} from "../src/index.js";

// Every test runs on vitest's fake clock: nothing here sleeps for real.

beforeEach(() => {
  vi.useFakeTimers({ now: 0 });
});

afterEach(() => {
  vi.useRealTimers();
});

/** Drains `stream`, recording each value with the fake clock's time when it arrived. */
async function timeline<T>(stream: AsyncIterable<T>, runFor: number): Promise<[T, number][]> {
  const seen: [T, number][] = [];
  const done = (async () => {
    for await (const value of stream) seen.push([value, Date.now()]);
  })();
  await vi.advanceTimersByTimeAsync(runFor);
  await done;
  return seen;
}

/** How `promise` stands once pending callbacks have run: settled, or still pending. */
async function peek<T>(promise: Promise<T>): Promise<["fulfilled", T] | ["rejected", unknown] | ["pending"]> {
  let state: ["fulfilled", T] | ["rejected", unknown] | ["pending"] = ["pending"];
  promise.then(
    (value) => {
      state = ["fulfilled", value];
    },
    (error: unknown) => {
      state = ["rejected", error];
    },
  );
  for (let i = 0; i < 5; i++) await Promise.resolve();
  return state;
}

/** A scheduler that never fires on its own: it only records what is armed. */
function heldScheduler() {
  const armed = new Set<() => void>();
  const scheduler: TimerScheduler = {
    now: () => 0,
    schedule: (callback) => {
      armed.add(callback);
      return () => armed.delete(callback);
    },
  };
  return { scheduler, armed };
}

/** A scheduler on a hand-advanced clock: `fireNext()` jumps to the next armed timer and fires it. */
function steppedScheduler() {
  let now = 0;
  const armed = new Map<() => void, number>();
  const scheduler: TimerScheduler = {
    now: () => now,
    schedule: (callback, delayMs) => {
      armed.set(callback, now + delayMs);
      return () => armed.delete(callback);
    },
  };
  const fireNext = (): void => {
    const [callback, at] = [...armed][0]!;
    armed.delete(callback);
    now = at;
    callback();
  };
  return { scheduler, armed, fireNext };
}

/** An `AbortSignalLike` the test aborts by hand, counting the listeners it holds. */
class HandSignal implements AbortSignalLike {
  aborted = false;
  readonly listeners = new Set<() => void>();
  addEventListener(_type: "abort", listener: () => void): void {
    this.listeners.add(listener);
  }
  removeEventListener(_type: "abort", listener: () => void): void {
    this.listeners.delete(listener);
  }
}

/** The system scheduler with every timer firing `offsetMs` late (or early, when negative). */
const skewed = (offsetMs: number): TimerScheduler => ({
  now: () => Date.now(),
  schedule: (callback, delayMs) => systemScheduler.schedule(callback, delayMs + offsetMs),
});

describe("secondsCounter — TimedData.swift Int/TimeInterval.secondsCounter", () => {
  it("yields 1…n once a second, starting one second in, then ends", async () => {
    expect(await timeline(secondsCounter(3), 10_000)).toEqual([
      [1, 1000],
      [2, 2000],
      [3, 3000],
    ]);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("continues from a previous count and truncates fractional seconds", async () => {
    const values = (await timeline(secondsCounter(2.9, { continuingFrom: 10 }), 10_000)).map(([v]) => v);
    expect(values).toEqual([11, 12]);
  });

  it("ends at once for zero seconds, without arming a timer", async () => {
    const counter = secondsCounter(0);
    expect(await counter.next()).toEqual({ done: true, value: undefined });
    expect(vi.getTimerCount()).toBe(0);
  });

  it("is lazy: no timer runs before the first next()", async () => {
    const counter = secondsCounter(3);
    await vi.advanceTimersByTimeAsync(5000);
    expect(vi.getTimerCount()).toBe(0);
    const first = counter.next();
    await vi.advanceTimersByTimeAsync(1000);
    expect(await first).toEqual({ done: false, value: 1 });
    expect(Date.now()).toBe(6000);
    await counter.return();
  });

  it("rejects a negative or non-finite duration", () => {
    expect(() => secondsCounter(-1)).toThrow(RangeError);
    expect(() => secondsCounter(Number.NaN)).toThrow(RangeError);
    expect(() => secondsCounter(Number.POSITIVE_INFINITY)).toThrow(RangeError);
    expect(() => secondsCounter(3, { continuingFrom: Number.NaN })).toThrow(RangeError);
  });

  it("is cancelled by breaking out of the loop", async () => {
    const seen: number[] = [];
    const done = (async () => {
      for await (const value of secondsCounter(10)) {
        seen.push(value);
        if (value === 2) break;
      }
    })();
    await vi.advanceTimersByTimeAsync(10_000);
    await done;
    expect(seen).toEqual([1, 2]);
    expect(vi.getTimerCount()).toBe(0);
  });
});

describe("countdown — TimedData.swift TimeInterval.countdown", () => {
  it("yields the seconds left once a second, ending at zero", async () => {
    expect(await timeline(countdown(3), 10_000)).toEqual([
      [2, 1000],
      [1, 2000],
      [0, 3000],
    ]);
  });

  it("keeps the fraction of a fractional start, as Swift's scan does", async () => {
    expect((await timeline(countdown(2.5), 10_000)).map(([v]) => v)).toEqual([1.5, 0.5]);
  });

  it("rejects a negative duration", () => {
    expect(() => countdown(-0.5)).toThrow(RangeError);
  });

  it("ends quietly when its signal aborts while the consumer waits", async () => {
    const controller = new AbortController();
    const stream = countdown(60, { signal: controller.signal });
    const first = stream.next();
    await vi.advanceTimersByTimeAsync(1000);
    expect(await first).toEqual({ done: false, value: 59 });
    const pending = stream.next();
    await vi.advanceTimersByTimeAsync(400);
    controller.abort();
    expect(await pending).toEqual({ done: true, value: undefined });
    expect(vi.getTimerCount()).toBe(0);
  });

  it("yields nothing when its signal is already aborted", async () => {
    const controller = new AbortController();
    controller.abort();
    expect(await countdown(5, { signal: controller.signal }).next()).toEqual({ done: true, value: undefined });
    expect(vi.getTimerCount()).toBe(0);
  });
});

describe("dateFlow — TimedData.swift Date.flow", () => {
  it("yields the scheduler's time once a second until the consumer leaves", async () => {
    const dates: number[] = [];
    const done = (async () => {
      for await (const date of dateFlow()) {
        dates.push(date.getTime());
        if (dates.length === 3) break;
      }
    })();
    await vi.advanceTimersByTimeAsync(10_000);
    await done;
    expect(dates).toEqual([1000, 2000, 3000]);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("reads the time from an injected scheduler", async () => {
    const clock: TimerScheduler = {
      now: () => Date.now() + 1_700_000_000_000,
      schedule: systemScheduler.schedule,
    };
    const stream = dateFlow({ scheduler: clock });
    const first = stream.next();
    await vi.advanceTimersByTimeAsync(1000);
    expect((await first).value).toEqual(new Date(1_700_000_001_000));
    await stream.return();
  });

  it("stays on the one-second grid when timers fire late", async () => {
    const stream = dateFlow({ scheduler: skewed(10) });
    const times: number[] = [];
    const done = (async () => {
      for await (const date of stream) {
        times.push(date.getTime());
        if (times.length === 4) break;
      }
    })();
    await vi.advanceTimersByTimeAsync(10_000);
    await done;
    // Latency does not accumulate: 1010, 2010, … rather than 1010, 2020, …
    expect(times).toEqual([1010, 2010, 3010, 4010]);
  });

  it("never yields one grid point twice when timers fire early", async () => {
    expect(await timeline(secondsCounter(3, { scheduler: skewed(-1) }), 10_000)).toEqual([
      [1, 999],
      [2, 1999],
      [3, 2999],
    ]);
  });

  it("gives a slow consumer one overdue tick at once and skips the ticks it missed", async () => {
    const stream = dateFlow();
    const first = stream.next();
    await vi.advanceTimersByTimeAsync(1000);
    expect((await first).value?.getTime()).toBe(1000);

    // The consumer is busy for 3.5 s: nothing is armed or buffered meanwhile.
    await vi.advanceTimersByTimeAsync(3500);
    expect(vi.getTimerCount()).toBe(0);

    // Asking again at 4.5 s gets one overdue tick immediately…
    expect((await stream.next()).value?.getTime()).toBe(4500);
    // …and the next one back on the grid, at 5 s.
    const next = stream.next();
    await vi.advanceTimersByTimeAsync(500);
    expect((await next).value?.getTime()).toBe(5000);
    await stream.return();
  });
});

const timedStreams: [string, (scheduler: TimerScheduler) => CancellableAsyncIterator<unknown>][] = [
  ["secondsCounter", (scheduler) => secondsCounter(5, { scheduler })],
  ["countdown", (scheduler) => countdown(5, { scheduler })],
  ["dateFlow", (scheduler) => dateFlow({ scheduler })],
];

describe.each(timedStreams)("%s ending while a next() is pending", (_name, open) => {
  it("return() resolves at once, settles the pending next() and leaves no timer scheduled", async () => {
    const { scheduler, armed } = heldScheduler();
    const stream = open(scheduler);
    const pending = stream.next();
    expect(armed.size).toBe(1);
    expect(await peek(stream.return())).toEqual(["fulfilled", { done: true, value: undefined }]);
    expect(await peek(pending)).toEqual(["fulfilled", { done: true, value: undefined }]);
    expect(armed.size).toBe(0);
    expect(await stream.next()).toEqual({ done: true, value: undefined });
    expect(armed.size).toBe(0);
  });

  it("return() before the first next() never arms a timer", async () => {
    const { scheduler, armed } = heldScheduler();
    const stream = open(scheduler);
    expect(await stream.return()).toEqual({ done: true, value: undefined });
    expect(await stream.next()).toEqual({ done: true, value: undefined });
    expect(armed.size).toBe(0);
  });

  it("break in a for-await loop leaves no timer scheduled", async () => {
    const { scheduler, armed, fireNext } = steppedScheduler();
    const loop = (async () => {
      let seen = 0;
      for await (const _ of open(scheduler)) if (++seen === 2) break;
      return seen;
    })();
    await peek(Promise.resolve());
    fireNext();
    await peek(Promise.resolve());
    fireNext();
    expect(await loop).toBe(2);
    expect(armed.size).toBe(0);
  });

  it("throw() rejects at once with the given error and leaves no timer scheduled", async () => {
    const { scheduler, armed } = heldScheduler();
    const stream = open(scheduler);
    const pending = stream.next();
    const reason = new Error("stop");
    expect(await peek(stream.throw(reason))).toEqual(["rejected", reason]);
    expect(await peek(pending)).toEqual(["fulfilled", { done: true, value: undefined }]);
    expect(armed.size).toBe(0);
  });
});

const finiteStreams: [string, (options: TimedDataOptions) => CancellableAsyncIterator<number>, number[]][] = [
  ["secondsCounter", (options) => secondsCounter(3, options), [1, 2, 3]],
  ["countdown", (options) => countdown(3, options), [2, 1, 0]],
];

describe.each(finiteStreams)("%s read by hand to its last value", (_name, open, expected) => {
  it("completes with the last tick: no abort listener and no timer remain", async () => {
    const { scheduler, armed, fireNext } = steppedScheduler();
    const signal = new HandSignal();
    const stream = open({ scheduler, signal });
    const seen: number[] = [];
    for (let n = 0; n < expected.length; n++) {
      const pending = stream.next();
      fireNext();
      const result = await pending;
      if (!result.done) seen.push(result.value);
    }
    expect(seen).toEqual(expected);
    // No extra next(): the last tick alone ended the stream.
    expect(signal.listeners.size).toBe(0);
    expect(armed.size).toBe(0);
    expect(await stream.next()).toEqual({ done: true, value: undefined });
    expect(armed.size).toBe(0);
  });

  it("completes with the last tick on the system scheduler too", async () => {
    const signal = new HandSignal();
    const stream = open({ signal });
    for (const value of expected) {
      const pending = stream.next();
      await vi.advanceTimersByTimeAsync(1000);
      expect(await pending).toEqual({ done: false, value });
    }
    expect(signal.listeners.size).toBe(0);
    expect(vi.getTimerCount()).toBe(0);
    expect(await stream.next()).toEqual({ done: true, value: undefined });
  });
});

describe("timed data with overlapping next() calls", () => {
  it("settles them in order, one tick apart, then ends", async () => {
    const stream = secondsCounter(3);
    const arrived: [IteratorResult<number, void>, number][] = [];
    const requests = [stream.next(), stream.next(), stream.next(), stream.next()].map((request) =>
      request.then((result) => {
        arrived.push([result, Date.now()]);
      }),
    );
    expect(vi.getTimerCount()).toBe(1);
    await vi.advanceTimersByTimeAsync(5000);
    await Promise.all(requests);
    expect(arrived).toEqual([
      [{ done: false, value: 1 }, 1000],
      [{ done: false, value: 2 }, 2000],
      [{ done: false, value: 3 }, 3000],
      [{ done: true, value: undefined }, 3000],
    ]);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("releases the armed timer on the injected scheduler when the signal aborts", async () => {
    const { scheduler, armed } = heldScheduler();
    const controller = new AbortController();
    const stream = dateFlow({ scheduler, signal: controller.signal });
    const pending = stream.next();
    expect(armed.size).toBe(1);
    controller.abort();
    expect(await pending).toEqual({ done: true, value: undefined });
    expect(armed.size).toBe(0);
  });
});

describe("a scheduler that calls back synchronously", () => {
  it("still yields every tick and ends", async () => {
    // Test schedulers often fire inside schedule(); the stream must not take the
    // canceller of a timer that has already fired for a pending one.
    const immediate: TimerScheduler = {
      now: () => 0,
      schedule(callback) {
        callback();
        return () => {};
      },
    };
    const values: number[] = [];
    for await (const value of secondsCounter(3, { scheduler: immediate })) values.push(value);
    expect(values).toEqual([1, 2, 3]);
  });
});
