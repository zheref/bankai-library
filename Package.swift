// swift-tools-version: 6.0
// Bankai Library — Apple package (SwiftPM).
//
// This manifest lives at the repository root because SwiftPM resolves a package from
// the root of its git repository. Sources live under apple/. The Apple package is
// tagged with bare semantic versions (X.Y.Z); the Android and JS packages use
// prefixed tags (android/vX.Y.Z, js/vX.Y.Z), which SwiftPM ignores.

import PackageDescription

let strictConcurrencySettings: [SwiftSetting] = [
    .swiftLanguageMode(.v5),
    .enableExperimentalFeature("StrictConcurrency", .when(platforms: []))
]

// BankaiUDF is new in this package and compiles in the Swift 6 language mode, so the
// compiler checks the store's isolation (it is not Sendable) and the README's examples.
let swift6Settings: [SwiftSetting] = [
    .swiftLanguageMode(.v6)
]

// Platforms are the higher floor of the two seeds; SwiftPM applies them package-wide.
let package = Package(
    name: "BankaiLibrary",
    platforms: [.macOS(.v10_15), .iOS(.v15), .tvOS(.v15), .watchOS(.v6), .macCatalyst(.v15)],
    products: [
        .library(name: "BankaiCore", targets: ["BankaiCore"]),
        .library(name: "BankaiApple", targets: ["BankaiApple"]),
        .library(name: "BankaiUDF", targets: ["BankaiUDF"]),
    ],
    targets: [
        .target(
            name: "BankaiCore",
            path: "apple/Sources/BankaiCore",
            swiftSettings: strictConcurrencySettings
        ),
        .target(
            name: "BankaiApple",
            dependencies: ["BankaiCore"],
            path: "apple/Sources/BankaiApple",
            swiftSettings: strictConcurrencySettings
        ),
        .target(
            name: "BankaiUDF",
            path: "apple/Sources/BankaiUDF",
            swiftSettings: swift6Settings
        ),
        .testTarget(
            name: "BankaiCoreTests",
            dependencies: ["BankaiCore"],
            path: "apple/Tests/BankaiCoreTests",
            swiftSettings: strictConcurrencySettings
        ),
        .testTarget(
            name: "BankaiAppleTests",
            dependencies: ["BankaiApple"],
            path: "apple/Tests/BankaiAppleTests",
            swiftSettings: strictConcurrencySettings
        ),
        .testTarget(
            name: "BankaiUDFTests",
            dependencies: ["BankaiUDF"],
            path: "apple/Tests/BankaiUDFTests",
            swiftSettings: swift6Settings
        ),
    ]
)
