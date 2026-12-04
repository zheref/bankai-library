//
//  StringExtensionsTests.swift
//  BankaiCoreTests
//
//  Ported from the Kotlin StringsTests and js/test/core.test.ts ("strings").
//

import Testing
@testable import BankaiCore

/// A seeded generator, so `String.random(using:)` can be checked deterministically.
struct SplitMix64: RandomNumberGenerator {
    var state: UInt64

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

struct StringExtensionsTests {

    @Test("camelCase lower-cases only the first character")
    func camelCase() {
        #expect("Event".camelCase() == "event")
        #expect("A".camelCase() == "a")
        #expect("QA".camelCase() == "qA")
        #expect("ToDo".camelCase() == "toDo")
        #expect("toto".camelCase() == "toto")
        #expect("".camelCase() == "")
    }

    @Test("random is 11 lower-case ASCII letters by default")
    func randomDefault() {
        let value = String.random()
        #expect(value.count == 11)
        #expect(value.allSatisfy { ("a"..."z").contains($0) })
    }

    @Test("random honours the length and never goes negative")
    func randomLength() {
        #expect(String.random(length: 3).count == 3)
        #expect(String.random(length: 0) == "")
        #expect(String.random(length: -2) == "")
    }

    @Test("random is reproducible with a seeded generator")
    func randomSeeded() {
        var first = SplitMix64(state: 42)
        var second = SplitMix64(state: 42)
        #expect(String.random(length: 16, using: &first) == String.random(length: 16, using: &second))
    }

    @Test("randomUUID is an upper-case RFC 4122 v4 UUID")
    func randomUUID() {
        let uuid = String.randomUUID
        #expect(uuid.count == 36)
        #expect(uuid == uuid.uppercased())
        #expect(Array(uuid)[14] == "4")
    }
}
