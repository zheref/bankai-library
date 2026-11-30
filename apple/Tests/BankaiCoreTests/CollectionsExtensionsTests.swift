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
}
