# Provenance — Apple package (SwiftPM)

Seeded on 2026-11-22 for [zheref/hatsu#618](https://github.com/zheref/hatsu/issues/618).

| Target | Seed source | Commit | Notes |
| --- | --- | --- | --- |
| `BankaiCore` | [zheref/BankaiCore](https://github.com/zheref/BankaiCore) `Sources/BankaiCore`, `Tests/BankaiCoreTests` | `b056f5c` (2025-05-25) | Copied as-is. `BankaiCore.swift` (an empty `import Combine` stub) was dropped. `AnyScheduler.swift` is vendored third-party code, now marked with a two-line attribution header; see [NOTICE.md](NOTICE.md). |
| `BankaiApple` | [zheref/BankaiApple](https://github.com/zheref/BankaiApple) `Sources/BankaiApple`, `Tests/BankaiAppleTests` | `a69891e` (2025-05-25) | Copied as-is. Three empty placeholder files were dropped: `BankaiApple.swift`, `Components/TextInput.swift` and `Modifiers/OnReturnPressModifier.swift` (the last two marked as moved into the app). |

## Ported within this monorepo

Modules added after the seed, each ported from a sibling package in this repository.

| Module | Ported from | Notes |
| --- | --- | --- |
| `BankaiUDF` (`apple/Sources/BankaiUDF/*.swift`) | `android/BankaiUDF/src/main/kotlin/redux/*.kt`, with the semantics and tests of `js/src/udf/index.ts` and `js/test/udf.test.ts` | Adapted MIT code (ReduxKotlin, redux.js); see [NOTICE.md](NOTICE.md). |
| `String.camelCase()`, `String.random(length:)` (`apple/Sources/BankaiCore/String+Extensions.swift`) | `android/BankaiCore/src/main/kotlin/utils/Strings.kt`, `js/src/strings.ts` | Default length 11, as in both. |
| `listMixing`, `Array.plusElements(of:)` (`apple/Sources/BankaiCore/Collections+Extensions.swift`) | `android/BankaiCore/src/main/kotlin/utils/Collections.kt`, `js/src/collections.ts` | Kotlin's `plusElementsOf(list)` is spelled `plusElements(of:)`. |
| `ZBinding` (`apple/Sources/BankaiCore/ZBinding.swift`) | `android/BankaiCore/src/main/kotlin/parity/Standard.kt`, `js/src/binding.ts` | Keeps the Kotlin name so it never collides with `SwiftUI.Binding`. |

Both standalone repositories were extracted from the polyglot
[zheref/Bankai](https://github.com/zheref/Bankai) monorepo (`Swift/BankaiCore`,
`Swift/BankaiApple`, last touched `46c94d7`). The standalone copies are the newer of the
two: they add the `FeatureFlags.swift` doc comments, and `BankaiApple` depends on
`BankaiCore`. That makes them the seed.

## What changed in the move

- One package, `BankaiLibrary`, with two products, `BankaiCore` and `BankaiApple`. Its
  manifest is the repository-root `Package.swift`, because SwiftPM resolves a package at
  its repository's root. The old remote `BankaiCore` dependency on `branch: "main"` became
  an in-package target dependency.
- Platforms take the **higher** floor of the two seeds, because SwiftPM's `platforms`
  apply to the whole package. That means `BankaiCore` moves from iOS 13 to iOS 15 (with
  tvOS and Mac Catalyst 15) to match `BankaiApple`, and a BankaiCore-only consumer
  inherits the higher floor. macOS stays at 10.15 and watchOS at 6. The maintained
  consumer deploys to iOS 17.0+ and macOS 12.4+, so it's unaffected.
- Swift settings are unchanged: Swift 5 language mode with the `StrictConcurrency`
  experimental flag, as in both seeds.
- Platforms: the manifest lists tvOS and watchOS for the whole package, as the seeds did,
  but `BankaiApple` doesn't build for them, and neither did its seed: the files involved
  are unchanged from it (UIKit colours and `UIDevice` those platforms lack, and an AppKit
  import outside macOS). The README's platform table says so; `BankaiCore` and
  `BankaiUDF` build for every listed platform.

## Not seeded

- `zheref/bankai-core` (archived) is the legacy version of Hatsu/Nen, not a component
  library. Nothing was taken from it (the maintainer's ruling, 2026-11-22).
- No employer or client code or data is in this package.
