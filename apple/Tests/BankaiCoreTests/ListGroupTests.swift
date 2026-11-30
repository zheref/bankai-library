//
//  ListGroupTests.swift
//  BankaiCoreTests
//
//  Mirrors js/test/core.test.ts ("ListGroup").
//

import Testing
@testable import BankaiCore

private struct Item: Identifiable, Hashable {
    let id: String
}

private struct Week: Printable, Hashable {
    let number: Int
    var printableDescription: String { "Week \(number)" }
}

struct ListGroupTests {

    @Test("names, mutates and compares groups")
    func namesMutatesCompares() {
        let a = Item(id: "a"), b = Item(id: "b"), c = Item(id: "c")
        var group = ListGroup(key: "today", elements: [a, b], title: "Today")
        #expect(group.displayName == "Today")
        #expect(group.groupName == "today")
        #expect(group.id == "today")

        group.append(c)
        #expect(group.remove(at: 0) == a)
        #expect(group.count == 2)
        #expect(group[0] == b)

        group[0] = c
        #expect(group.elements == [c, c])
    }

    @Test("equality and hashing use the key and elements only")
    func equality() {
        let items = [Item(id: "a")]
        let titled = ListGroup(key: "today", elements: items, isTrimmed: true, title: "Today")
        let plain = ListGroup(key: "today", elements: items)
        #expect(titled == plain)
        #expect(titled.hashValue == plain.hashValue)
        #expect(plain != ListGroup(key: "tomorrow", elements: items))
        #expect(plain != ListGroup(key: "today", elements: [Item]()))
    }

    @Test("falls back to the key's printable description")
    func printableKey() {
        let group = ListGroup(key: Week(number: 1), elements: [Item]())
        #expect(group.displayName == "Week 1")
        #expect(group.groupName == "Week 1")
        #expect(group.isEmpty)
        #expect(group.isTrimmed == false)
    }
}
