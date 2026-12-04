import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { type AbortSignalLike, type FlowEmitter, type FlowEvent, createFlow } from "../src/index.js";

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
  await tick();
  return state;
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
  abort(): void {
    this.aborted = true;
    for (const listener of [...this.listeners]) listener();
  }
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

  describe("ending while a next() is pending", () => {
    it("return() ends the flow at once: settles the pending next(), tears down once, drops the abort listener", async () => {
      const { state, collector } = handDriven<number>();
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });
      const pending = flow.next();
      expect(signal.listeners.size).toBe(1);

      expect(await peek(flow.return())).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(await peek(pending)).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(state.tornDown).toBe(1);
      expect(signal.listeners.size).toBe(0);
      expect(state.send!({ type: "value", value: 1 })).toBe(false);
      expect(await flow.next()).toEqual({ done: true, value: undefined });
      await flow.return();
      expect(state.tornDown).toBe(1);
    });

    it("throw() ends the flow at once, tears down once and rejects with the given error", async () => {
      const { state, collector } = handDriven<number>();
      const flow = createFlow(collector);
      const pending = flow.next();
      const reason = new Error("consumer gave up");

      expect(await peek(flow.throw(reason))).toEqual(["rejected", reason]);
      expect(await peek(pending)).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(state.tornDown).toBe(1);
      expect(state.send!({ type: "complete" })).toBe(false);
      expect(await flow.next()).toEqual({ done: true, value: undefined });
    });

    it("return() before the first next() never starts the producer", async () => {
      const collector = vi.fn();
      const flow = createFlow(collector);
      expect(await flow.return()).toEqual({ done: true, value: undefined });
      expect(await flow.next()).toEqual({ done: true, value: undefined });
      expect(collector).not.toHaveBeenCalled();
    });

    it("settles overlapping next() calls in the order they were made", async () => {
      const { state, collector } = handDriven<string>();
      const flow = createFlow(collector);
      const order: string[] = [];
      const requests = [flow.next(), flow.next(), flow.next(), flow.next()].map((request, index) =>
        request.then((result) => {
          order.push(`${index}:${result.done ? "done" : result.value}`);
          return result;
        }),
      );
      state.send!({ type: "value", value: "a" });
      await tick();
      state.send!({ type: "value", value: "b" });
      state.send!({ type: "value", value: "c" });
      state.send!({ type: "complete" });
      await Promise.all(requests);
      expect(order).toEqual(["0:a", "1:b", "2:c", "3:done"]);
    });

    it("rejects only the first of several waiting next() calls when the producer fails", async () => {
      const { state, collector } = handDriven<number>();
      const flow = createFlow(collector);
      const first = flow.next();
      const second = flow.next();
      const boom = new Error("boom");
      state.send!({ type: "failure", error: boom });
      expect(await peek(first)).toEqual(["rejected", boom]);
      expect(await peek(second)).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(state.tornDown).toBe(1);
    });

    it("discards buffered values on return()", async () => {
      const flow = createFlow<number>((send) => {
        send({ type: "value", value: 1 });
        send({ type: "value", value: 2 });
      });
      expect(await flow.next()).toEqual({ done: false, value: 1 });
      await flow.return();
      expect(await flow.next()).toEqual({ done: true, value: undefined });
    });
  });

  describe("an abort after the producer ended, with values still buffered", () => {
    /** A collector that sends 1, 2, 3 and then `ending` at once, counting teardowns. */
    const endingAfterThree = (ending: FlowEvent<number>) => {
      const state = { tornDown: 0 };
      const collector = (send: FlowEmitter<number>) => {
        for (const value of [1, 2, 3]) send({ type: "value", value });
        send(ending);
        return () => {
          state.tornDown += 1;
        };
      };
      return { state, collector };
    };

    it.each<[string, FlowEvent<number>]>([
      ["complete", { type: "complete" }],
      ["failure", { type: "failure", error: new Error("queued failure") }],
    ])("ends the flow quietly after %s: no buffered value, no queued failure", async (_name, ending) => {
      const { state, collector } = endingAfterThree(ending);
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });

      expect(await flow.next()).toEqual({ done: false, value: 1 });
      // The teardown ran when the producer ended, not later.
      expect(state.tornDown).toBe(1);

      signal.abort();
      expect(await peek(flow.next())).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(await peek(flow.next())).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(signal.listeners.size).toBe(0);
      expect(state.tornDown).toBe(1);
    });

    it("ends quietly when the signal is already aborted at the next pull, before its listener ran", async () => {
      // Another listener on the same signal may pull before the flow's own listener runs.
      const { collector } = endingAfterThree({ type: "complete" });
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });
      expect(await flow.next()).toEqual({ done: false, value: 1 });
      signal.aborted = true;
      expect(await peek(flow.next())).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(signal.listeners.size).toBe(0);
    });

    it("releases the abort listener once the last buffered value is delivered", async () => {
      const { collector } = endingAfterThree({ type: "complete" });
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });
      expect(await flow.next()).toEqual({ done: false, value: 1 });
      expect(await flow.next()).toEqual({ done: false, value: 2 });
      expect(signal.listeners.size).toBe(1);
      expect(await flow.next()).toEqual({ done: false, value: 3 });
      expect(signal.listeners.size).toBe(0);
      expect(await flow.next()).toEqual({ done: true, value: undefined });
    });

    it("keeps the abort listener until a queued failure is delivered", async () => {
      const boom = new Error("queued failure");
      const { collector } = endingAfterThree({ type: "failure", error: boom });
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });
      for (const value of [1, 2, 3]) expect(await flow.next()).toEqual({ done: false, value });
      expect(signal.listeners.size).toBe(1);
      await expect(flow.next()).rejects.toBe(boom);
      expect(signal.listeners.size).toBe(0);
      expect(await flow.next()).toEqual({ done: true, value: undefined });
    });

    it("releases the abort listener when the consumer leaves with values still buffered", async () => {
      const { state, collector } = endingAfterThree({ type: "complete" });
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });
      expect(await flow.next()).toEqual({ done: false, value: 1 });
      await flow.return();
      expect(signal.listeners.size).toBe(0);
      expect(state.tornDown).toBe(1);
      expect(await flow.next()).toEqual({ done: true, value: undefined });
    });

    it("releases the abort listener at once when the producer ends with nothing buffered", async () => {
      const { state, collector } = handDriven<number>();
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });
      const pending = flow.next();
      state.send!({ type: "value", value: 1 });
      state.send!({ type: "complete" });
      expect(await pending).toEqual({ done: false, value: 1 });
      expect(signal.listeners.size).toBe(0);
      expect(state.tornDown).toBe(1);
    });
  });

  describe("when a teardown or a finished collector throws", () => {
    const realQueueMicrotask = globalThis.queueMicrotask;
    let rethrown: unknown[] = [];

    beforeEach(() => {
      rethrown = [];
      // Capture what the flow re-throws asynchronously instead of letting it reach the
      // runner as an uncaught exception — the same convention as RepositoryFlow's handlers.
      vi.spyOn(globalThis, "queueMicrotask").mockImplementation((callback) =>
        realQueueMicrotask(() => {
          try {
            callback();
          } catch (error) {
            rethrown.push(error);
          }
        }),
      );
    });

    afterEach(() => {
      vi.restoreAllMocks();
    });

    const throwingTeardown = (error: Error) => {
      const state: { send?: FlowEmitter<number> } = {};
      const collector = (send: FlowEmitter<number>) => {
        state.send = send;
        return () => {
          throw error;
        };
      };
      return { state, collector };
    };

    it("never throws into the producer's send({ type: 'complete' }), and still ends iteration", async () => {
      const boom = new Error("teardown");
      const { state, collector } = throwingTeardown(boom);
      const flow = createFlow(collector);
      const pending = flow.next();
      expect(() => state.send!({ type: "complete" })).not.toThrow();
      expect(await pending).toEqual({ done: true, value: undefined });
      await tick();
      expect(rethrown).toEqual([boom]);
    });

    it("never throws into the producer's send({ type: 'failure' }), and still delivers the failure", async () => {
      const boom = new Error("teardown");
      const failure = new Error("producer failed");
      const { state, collector } = throwingTeardown(boom);
      const flow = createFlow(collector);
      const pending = flow.next();
      expect(() => state.send!({ type: "failure", error: failure })).not.toThrow();
      await expect(pending).rejects.toBe(failure);
      await tick();
      expect(rethrown).toEqual([boom]);
    });

    it("never throws into the abort dispatch, and still ends iteration", async () => {
      const boom = new Error("teardown");
      const { collector } = throwingTeardown(boom);
      const signal = new HandSignal();
      const flow = createFlow(collector, { signal });
      const pending = flow.next();
      expect(() => signal.abort()).not.toThrow();
      expect(await pending).toEqual({ done: true, value: undefined });
      await tick();
      expect(rethrown).toEqual([boom]);
    });

    it("reports it asynchronously when a real AbortController aborts", async () => {
      const boom = new Error("teardown");
      const { collector } = throwingTeardown(boom);
      const controller = new AbortController();
      const flow = createFlow(collector, { signal: controller.signal });
      const pending = flow.next();
      controller.abort();
      expect(await pending).toEqual({ done: true, value: undefined });
      await tick();
      expect(rethrown).toEqual([boom]);
    });

    it("never rejects the consumer's return(), and reports the error asynchronously", async () => {
      const boom = new Error("teardown");
      const { collector } = throwingTeardown(boom);
      const flow = createFlow(collector);
      const pending = flow.next();
      expect(await peek(flow.return())).toEqual(["fulfilled", { done: true, value: undefined }]);
      expect(await pending).toEqual({ done: true, value: undefined });
      expect(rethrown).toEqual([boom]);
    });

    it("rejects the consumer's throw() with its own error, and reports the teardown's asynchronously", async () => {
      const boom = new Error("teardown");
      const reason = new Error("consumer gave up");
      const { collector } = throwingTeardown(boom);
      const flow = createFlow(collector);
      const pending = flow.next();
      expect(await peek(flow.throw(reason))).toEqual(["rejected", reason]);
      expect(await pending).toEqual({ done: true, value: undefined });
      expect(rethrown).toEqual([boom]);
    });

    it("tears down once and reports once when a for-await loop breaks", async () => {
      const boom = new Error("teardown");
      let tornDown = 0;
      const flow = createFlow<number>((send) => {
        send({ type: "value", value: 1 });
        return () => {
          tornDown += 1;
          throw boom;
        };
      });
      for await (const _ of flow) break;
      await tick();
      expect(tornDown).toBe(1);
      expect(rethrown).toEqual([boom]);
    });

    it("reports a teardown that throws once the collector returns after completing", async () => {
      const boom = new Error("teardown");
      const flow = createFlow<number>((send) => {
        send({ type: "value", value: 1 });
        send({ type: "complete" });
        return () => {
          throw boom;
        };
      });
      expect(await drain(flow)).toEqual([1]);
      await tick();
      expect(rethrown).toEqual([boom]);
    });

    it("reports a collector that throws after it completed, keeping the completion", async () => {
      const late = new Error("after complete");
      const flow = createFlow<number>((send) => {
        send({ type: "value", value: 1 });
        send({ type: "complete" });
        throw late;
      });
      expect(await drain(flow)).toEqual([1]);
      await tick();
      expect(rethrown).toEqual([late]);
    });
  });
});

describe("createFlow — a next() made from inside the collector", () => {
  it("settles after the next() that started the flow", async () => {
    let inner: Promise<IteratorResult<number, void>> | undefined;
    const flow = createFlow<number>((send) => {
      inner = flow.next();
      send({ type: "value", value: 1 });
      send({ type: "value", value: 2 });
    });
    const outer = flow.next();
    expect(await peek(outer)).toEqual(["fulfilled", { done: false, value: 1 }]);
    expect(await peek(inner as Promise<IteratorResult<number, void>>)).toEqual([
      "fulfilled",
      { done: false, value: 2 },
    ]);
    await flow.return();
  });

  it("keeps request order when the collector sends before asking", async () => {
    let inner: Promise<IteratorResult<number, void>> | undefined;
    const flow = createFlow<number>((send) => {
      send({ type: "value", value: 1 });
      inner = flow.next();
      send({ type: "value", value: 2 });
      send({ type: "complete" });
    });
    const outer = flow.next();
    expect(await peek(outer)).toEqual(["fulfilled", { done: false, value: 1 }]);
    expect(await peek(inner as Promise<IteratorResult<number, void>>)).toEqual([
      "fulfilled",
      { done: false, value: 2 },
    ]);
    expect(await flow.next()).toEqual({ done: true, value: undefined });
  });
});
