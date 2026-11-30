/**
 * The few host globals this package calls. Node 20+ and every modern browser provide
 * them, but the ES2022 lib does not declare them, so they are typed here instead of
 * compiling against the DOM lib or `@types/node`. That keeps the build failing on any
 * browser-only or Node-only API, and keeps both out of the emitted typings.
 *
 * Internal: not exported from the package entry points.
 */
interface HostGlobals {
  queueMicrotask(callback: () => void): void;
  readonly crypto: { randomUUID(): string };
  setTimeout(callback: () => void, delayMs: number): unknown;
  clearTimeout(handle: unknown): void;
}

/** `globalThis`, typed with only the host globals the package uses. Read at call time. */
export const host = globalThis as unknown as HostGlobals;
