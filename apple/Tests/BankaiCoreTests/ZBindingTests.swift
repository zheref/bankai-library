//
//  ZBindingTests.swift
//  BankaiCoreTests
//
//  Ported from js/test/core.test.ts ("Binding") and the Kotlin ZBinding.
//

import Testing
@testable import BankaiCore

struct ZBindingTests {

    @Test("create owns its value")
    func owned() {
        let owned = ZBinding.create(1)
        owned.set(2)
        #expect(owned.current == 2)
        #expect(owned.get() == 2)
    }

    @Test("copies of an owned binding share the value")
    func sharedAcrossCopies() {
        let owned = ZBinding.create("a")
        let copy = owned
        copy.set("b")
        #expect(owned.current == "b")
    }

    @Test("constant ignores set")
    func constant() {
        let fixed = ZBinding.constant("x")
        fixed.set("y")
        #expect(fixed.get() == "x")
    }

    @Test("init wraps caller-supplied accessors")
    func wrapped() {
        var backing = 0
        let wrapped = ZBinding(get: { backing }, set: { backing = $0 })
        wrapped.set(5)
        #expect(backing == 5)
        backing = 7
        #expect(wrapped.current == 7)
    }
}
