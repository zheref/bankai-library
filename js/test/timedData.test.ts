import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { type TimerScheduler, countdown, dateFlow, secondsCounter, systemScheduler } from "../src/index.js";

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
