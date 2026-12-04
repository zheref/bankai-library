# Bankai Library — JavaScript / TypeScript (npm)

This package holds the same primitives as the Swift and Kotlin packages, for any
ES2022 runtime (Node 20+, modern browsers). It's ESM only, ships typings, and has no
runtime dependencies.

> **Name pending, not published.** The package has no published name yet. `package.json`
> carries the generic placeholder `package-name-pending` and `"private": true`, so
> `npm publish` refuses and nothing is on the registry. The maintainer picks the name;
> `<package>` below stands for it, and the command will not work until the first release.

```sh
npm install <package>
```

## What's in it

| Import | Contents |
| --- | --- |
| `<package>` | `Repository` / `RepositoryFlow` (local-first fetch, merging remote snapshots by `updatedAt`), `FeatureFlag` + `InMemoryFeatureFlagService`, `ListGroup`, `OpStack`, `Duration` / `readable` / date helpers, collection and string helpers, `Binding`. |
| `<package>/udf` | A Redux-style store: `createStore`, `applyMiddleware`, `combineReducers` (sequential), `compose`, `middleware`, `createThunkMiddleware` (typed `ThunkDispatch`), `isInternalAction`. |

```ts
import { Repository, readable, Duration } from "<package>";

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
import {
  type Reducer,
  applyMiddleware,
  createStore,
  createThunkMiddleware,
  isInternalAction,
} from "<package>/udf";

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
  happens only on the maintainer's go. The first publish needs the name settled in
  `package.json` (and the rights to publish under it) and `"private": true` removed.
- Changes are recorded in [CHANGELOG.md](CHANGELOG.md).

## Develop

```sh
cd js
npm ci --ignore-scripts   # what CI runs; no dependency needs its install script
npm run typecheck && npm test && npm run build
```

Where each module was ported from, and every deliberate difference:
[PROVENANCE.md](PROVENANCE.md). Third-party notices: [NOTICE.md](NOTICE.md).
