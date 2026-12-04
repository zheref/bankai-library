# Bankai Library — JavaScript / TypeScript (npm)

`@zheref/bankai-core` holds the same primitives as the Swift and Kotlin packages, for any
ES2022 runtime (Node 20+, modern browsers). It's ESM only, ships typings, and has no
runtime dependencies.

> **Provisional name, not yet published.** `@zheref/bankai-core` is a placeholder until
> the maintainer picks the published name (the alternatives on the table are
> `@zheref/bankai` and `@zheref/bankai-library`). Until then `package.json` carries
> `"private": true`, so `npm publish` refuses; nothing is on the registry yet, and the
> command below will not work until the first release.

```sh
npm install @zheref/bankai-core
```

## What's in it

| Import | Contents |
| --- | --- |
| `@zheref/bankai-core` | `Repository` / `RepositoryFlow` (local-first fetch, merging remote snapshots by `updatedAt`), `FeatureFlag` + `InMemoryFeatureFlagService`, `ListGroup`, `OpStack`, `Duration` / `readable` / date helpers, collection and string helpers, `Binding`, timed data (`secondsCounter`, `countdown`, `dateFlow` on an injectable `TimerScheduler`), `createFlow` (a callback producer as an async iterator). |
| `@zheref/bankai-core/udf` | A Redux-style store: `createStore`, `applyMiddleware`, `combineReducers` (sequential), `compose`, `middleware`, `createThunkMiddleware` (typed `ThunkDispatch`), `isInternalAction`. |

```ts
import { Repository, readable, Duration } from "@zheref/bankai-core";

const repository = new Repository(localSource).addRemote(apiSource);
repository
  .fetch()
  .onLocal((items) => render(items))
  .onRemote((items, remote) => render(items))
  .onCompletion(() => setLoading(false))
  .run();

// or: for await (const snapshot of repository.fetch().snapshots()) { … }

readable(Duration.weeks(20)); // "4 months"
```

Timed data are single-use async iterators: nothing runs until you iterate, and leaving the
loop, calling `return()` or aborting an `AbortSignal` cancels the timer at once — even
while a `next()` is waiting, which then settles with `{ done: true }`. Pass a `scheduler`
(or use fake timers) to test them without waiting.

```ts
import { countdown, dateFlow, secondsCounter } from "@zheref/bankai-core";

for await (const left of countdown(10)) renderTimer(left); // 9, 8, … 0, one a second

const controller = new AbortController();
for await (const now of dateFlow({ signal: controller.signal })) renderClock(now);
// elsewhere: controller.abort() ends the loop quietly

secondsCounter(90, { continuingFrom: 30 }); // 31, 32, … 120
```

`createFlow` turns any callback producer into the same kind of stream. Values wait in a
buffer (unbounded unless you pass `bufferSize`) until the loop asks for them, and the
teardown you return runs once, whenever the flow ends — including a `return()` while a
`next()` waits on a silent producer. A teardown that throws is re-thrown asynchronously
(reported as uncaught), never into your producer or the abort, and the flow still ends:

```ts
import { createFlow } from "@zheref/bankai-core";

const messages = createFlow<string>((send) => {
  const socket = new WebSocket(url);
  socket.onmessage = (event) => send({ type: "value", value: String(event.data) });
  socket.onclose = () => send({ type: "complete" });
  socket.onerror = () => send({ type: "failure", error: new Error("socket error") });
  return () => socket.close();
});
for await (const message of messages) handle(message); // `break` closes the socket
```

```ts
import {
  type Reducer,
  applyMiddleware,
  createStore,
  createThunkMiddleware,
  isInternalAction,
} from "@zheref/bankai-core/udf";

type Deposit = { amount: number };

// Reducers also receive the store's own INIT and REPLACE actions, and their type says
// so: leave out the isInternalAction check and this doesn't compile.
const balance: Reducer<number, Deposit> = (state, action) =>
  isInternalAction(action) ? state : state + action.amount;

const store = createStore(balance, 0);
store.dispatch({ amount: 5 });

// With the thunk middleware, dispatch is a ThunkDispatch: it takes Deposits and thunks
// (a thunk can dispatch nested thunks) and returns a thunk's result. Thunks never reach
// the reducer.
const bank = createStore(balance, 0, applyMiddleware(createThunkMiddleware()));
const total = bank.dispatch((dispatch, getState) => {
  dispatch({ amount: 5 });
  return getState(); // total: number
});
```

## Versioning and release

- [SemVer](https://semver.org). The version is `package.json`'s `version`.
- Releases are tagged `js/vX.Y.Z`. The prefix keeps the tag out of the bare `X.Y.Z`
  namespace SwiftPM uses for the Apple package, so each stack versions independently.
- Publishing is `npm publish` from `js/` (it runs typecheck, tests and the build first). It
  needs the `@zheref` npm scope, and it happens only on the maintainer's go. The first
  publish also needs the name settled and `"private": true` removed from `package.json`.
- Changes are recorded in [CHANGELOG.md](CHANGELOG.md).

## Develop

```sh
cd js
npm ci --ignore-scripts   # what CI runs; no dependency needs its install script
npm run typecheck && npm test && npm run build
```

Developing needs Node 20.19+, 22.12+ or 24+: the test runner (vitest 4) brings in vite 8,
whose `engines` start there. Using the package needs only Node 20+.

Where each module was ported from, and every deliberate difference:
[PROVENANCE.md](PROVENANCE.md). Third-party notices: [NOTICE.md](NOTICE.md).
