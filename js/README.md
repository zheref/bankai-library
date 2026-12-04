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
| `@zheref/bankai-core` | `Repository` / `RepositoryFlow` (local-first fetch, merging remote snapshots by `updatedAt`), `FeatureFlag` + `InMemoryFeatureFlagService`, `ListGroup`, `OpStack`, `Duration` / `readable` / date helpers, collection and string helpers, `Binding`. |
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

```ts
import { type Reducer, createStore, isInternalAction } from "@zheref/bankai-core/udf";

type Deposit = { amount: number };

// Reducers also receive the store's own INIT and REPLACE actions, and their type says
// so: leave out the isInternalAction check and this doesn't compile.
const balance: Reducer<number, Deposit> = (state, action) =>
  isInternalAction(action) ? state : state + action.amount;

const store = createStore(balance, 0);
store.dispatch({ amount: 5 });
```

With the thunk middleware, the store's `dispatch` is a `ThunkDispatch`: it takes your
actions and thunks, a thunk can dispatch nested thunks, and dispatching one returns its
result. Thunks never reach the reducer.

```ts
import { applyMiddleware, createThunkMiddleware } from "@zheref/bankai-core/udf";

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

Where each module was ported from, and every deliberate difference:
[PROVENANCE.md](PROVENANCE.md). Third-party notices: [NOTICE.md](NOTICE.md).
