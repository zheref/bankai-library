//
//  CollectionsExtensionsTests.swift
//  BankaiCoreTests
//
//  Ported from the Kotlin CollectionTests and js/test/core.test.ts ("collections").
//

import Testing
@testable import BankaiCore

struct CollectionsExtensionsTests {

    @Test("listMixing joins lists in order, repeated elements included")
    func listMixingKeepsOrder() {
        #expect(listMixing([1, 2, 3], [4, 5, 6], [5, 6, 7]) == [1, 2, 3, 4, 5, 6, 5, 6, 7])
        #expect(listMixing([Int]()) == [])
        #expect(listMixing(["a"]) == ["a"])
    }

    @Test("plusElements(of:) appends without touching either array")
    func plusElementsOf() {
        let items = [1, 2, 3]
        let more = [4, 5, 6]
        #expect(items.plusElements(of: more) == [1, 2, 3, 4, 5, 6])
        #expect(items == [1, 2, 3])
        #expect(more == [4, 5, 6])
        #expect([Int]().plusElements(of: []) == [])
    }

    @Test("subscript(safe:) returns nil out of bounds")
    func safeSubscript() {
        #expect([1, 2][safe: 1] == 2)
        #expect([1, 2][safe: 2] == nil)
        #expect([1, 2][safe: -1] == nil)
        #expect([Int]()[safe: 0] == nil)
        #expect("ab"[safe: "ab".startIndex] == "a")
    }

    @Test("first(_:) takes up to n elements")
    func firstN() {
        #expect([1, 2, 3].first(2) == [1, 2])
        #expect([1, 2, 3].first(5) == [1, 2, 3])
        #expect([1, 2, 3].first(0) == [])
        #expect([1, 2, 3].first(-1) == [])
    }

    @Test("bisect splits by the predicate, keeping order on each side")
    func bisect() {
        let split = [1, 2, 3, 4].bisect { $0 % 2 == 0 }
        #expect(split.matching == [2, 4])
        #expect(split.nonMatching == [1, 3])
        let none = [Int]().bisect { _ in true }
        #expect(none.matching.isEmpty && none.nonMatching.isEmpty)
    }
}
