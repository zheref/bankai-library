import { describe, expect, it, vi } from "vitest";
import { type FlowEmitter, createFlow } from "../src/index.js";

async function drain<T>(stream: AsyncIterable<T>): Promise<T[]> {
  const values: T[] = [];
  for await (const value of stream) values.push(value);
  return values;
}

/** A producer the test drives by hand, recording how often it was torn down. */
function handDriven<T>() {
  const state: { send?: FlowEmitter<T>; started: number; tornDown: number } = { started: 0, tornDown: 0 };
  const collector = (send: FlowEmitter<T>) => {
    state.started += 1;
    state.send = send;
    return () => {
      state.tornDown += 1;
    };
  };
  return { state, collector };
}

/** Lets pending promise callbacks run; no timers involved. */
async function tick(): Promise<void> {
  for (let i = 0; i < 5; i++) await Promise.resolve();
}

describe("createFlow — Kotlin createFlow / Swift AnyPublisher.create", () => {
  it("delivers values sent synchronously, then completes — like TimedData.swift's testPublisher", async () => {
    const teardown = vi.fn();
    const flow = createFlow<number>((send) => {
      for (let n = 0; n < 7; n++) send({ type: "value", value: n });
      send({ type: "complete" });
      return teardown;
    });
    expect(await drain(flow)).toEqual([0, 1, 2, 3, 4, 5, 6]);
    expect(teardown).toHaveBeenCalledTimes(1);
  });

  it("delivers a timed producer's values — ported from ConvenienceTests.kt testCreateFlow_v1", async () => {
    vi.useFakeTimers();
    try {
      const flow = createFlow<number>((send) => {
        let elapsed = 0;
        const handle = setInterval(() => {
          elapsed += 1;
          send({ type: "value", value: elapsed });
          if (elapsed === 5) send({ type: "complete" });
        }, 1000);
        return () => clearInterval(handle);
      });
      const result = drain(flow);
      await vi.advanceTimersByTimeAsync(5000);
      expect(await result).toEqual([1, 2, 3, 4, 5]);
      expect(vi.getTimerCount()).toBe(0);
    } finally {
      vi.useRealTimers();
    }
  });

  it("is lazy: the collector runs on the first next()", async () => {
    const { state, collector } = handDriven<string>();
    const flow = createFlow(collector);
    expect(state.started).toBe(0);
    const first = flow.next();
    expect(state.started).toBe(1);
    state.send!({ type: "value", value: "a" });
    expect(await first).toEqual({ done: false, value: "a" });
    await flow.return();
  });

  it("delivers values sent over time, and tears down as soon as the producer completes", async () => {
    const { state, collector } = handDriven<number>();
    const seen = drain(createFlow(collector));
    await tick();
    expect(state.send!({ type: "value", value: 1 })).toBe(true);
    await tick();
    expect(state.send!({ type: "value", value: 2 })).toBe(true);
    expect(state.send!({ type: "complete" })).toBe(true);
    expect(state.tornDown).toBe(1);
    expect(state.send!({ type: "value", value: 3 })).toBe(false);
    expect(await seen).toEqual([1, 2]);
    expect(state.tornDown).toBe(1);
  });

  it("throws the producer's failure after the values sent before it", async () => {
    const boom = new Error("boom");
    const teardown = vi.fn();
    const flow = createFlow<number>((send) => {
      send({ type: "value", value: 1 });
      send({ type: "failure", error: boom });
      return teardown;
    });
    const seen: number[] = [];
    await expect(
      (async () => {
        for await (const value of flow) seen.push(value);
      })(),
    ).rejects.toBe(boom);
    expect(seen).toEqual([1]);
    expect(teardown).toHaveBeenCalledTimes(1);
  });

  it("fails with the error a collector throws", async () => {
    const boom = new Error("collector");
    const flow = createFlow<number>(() => {
      throw boom;
    });
    await expect(flow.next()).rejects.toBe(boom);
  });

  it("tears down once when the consumer breaks out, and drops later events", async () => {
    const { state, collector } = handDriven<number>();
    const consumed = (async () => {
      for await (const value of createFlow(collector)) {
        if (value === 2) break;
      }
    })();
    await tick();
    state.send!({ type: "value", value: 1 });
    state.send!({ type: "value", value: 2 });
    state.send!({ type: "value", value: 3 });
    await consumed;
    expect(state.tornDown).toBe(1);
    expect(state.send!({ type: "value", value: 4 })).toBe(false);
    expect(state.send!({ type: "complete" })).toBe(false);
    expect(state.tornDown).toBe(1);
  });

  it("ends quietly and tears down when its signal aborts while the consumer waits", async () => {
    const { state, collector } = handDriven<number>();
    const controller = new AbortController();
    const flow = createFlow(collector, { signal: controller.signal });
    const pending = flow.next();
    controller.abort();
    expect(await pending).toEqual({ done: true, value: undefined });
    expect(state.tornDown).toBe(1);
    expect(state.send!({ type: "value", value: 1 })).toBe(false);
  });

  it("never starts the producer when its signal is already aborted", async () => {
    const collector = vi.fn();
    const controller = new AbortController();
    controller.abort();
    expect(await createFlow(collector, { signal: controller.signal }).next()).toEqual({
      done: true,
      value: undefined,
    });
    expect(collector).not.toHaveBeenCalled();
  });

  it("drops the newest values once a bounded buffer is full", async () => {
    const accepted: boolean[] = [];
    const flow = createFlow<number>(
      (send) => {
        for (let n = 1; n <= 4; n++) accepted.push(send({ type: "value", value: n }));
        send({ type: "complete" });
      },
      { bufferSize: 2 },
    );
    expect(await drain(flow)).toEqual([1, 2]);
    expect(accepted).toEqual([true, true, false, false]);
  });

  it("rejects a buffer size that is not a positive integer or Infinity", () => {
    expect(() => createFlow(() => {}, { bufferSize: 0 })).toThrow(RangeError);
    expect(() => createFlow(() => {}, { bufferSize: 1.5 })).toThrow(RangeError);
    expect(() => createFlow(() => {}, { bufferSize: Number.NaN })).toThrow(RangeError);
    expect(() => createFlow(() => {}, { bufferSize: Number.POSITIVE_INFINITY })).not.toThrow();
  });

  it("bridges an EventTarget and removes its listener on break", async () => {
    const target = new EventTarget();
    const remove = vi.spyOn(target, "removeEventListener");
    const flow = createFlow<string>((send) => {
      const listener = (event: Event) => send({ type: "value", value: event.type });
      target.addEventListener("ping", listener);
      return () => target.removeEventListener("ping", listener);
    });
    const seen: string[] = [];
    const consumed = (async () => {
      for await (const type of flow) {
        seen.push(type);
        if (seen.length === 2) break;
      }
    })();
    await tick();
    target.dispatchEvent(new Event("ping"));
    target.dispatchEvent(new Event("ping"));
    await consumed;
    expect(seen).toEqual(["ping", "ping"]);
    expect(remove).toHaveBeenCalledTimes(1);
  });
});
