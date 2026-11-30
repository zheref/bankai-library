//
//  OpStackTests.swift
//  BankaiCoreTests
//
//  Mirrors js/test/core.test.ts ("OpStack").
//

import Testing
@testable import BankaiCore

struct OpStackTests {

    @Test("counts progress, collects failures and resets once everything resolves")
    func lifecycle() {
        var stack = OpStack.loading(op: .starting("load"), in: "home")
        stack.push(.starting("sync"))
        stack.push(Op(name: "telemetry", status: .ongoing, isProgressCountable: false))
        #expect(stack.scheduledOpsCount == 2)
        #expect(stack.resolvedOpsCount == 0)

        stack.failed("sync", withError: OpError(message: "offline", recoverable: true))
        #expect(stack.resolvedOpsCount == 1)
        #expect(stack.scheduledOpsCount == 1)
        #expect(stack.failureMessages == ["offline"])

        stack.completed("load")
        stack.completed("missing")
        #expect(stack.ops.count == 3)
        #expect(stack.resolvedOpsCount == 2)

        stack.completed("telemetry")
        #expect(stack.ops.isEmpty)
        #expect(stack.failureMessages.isEmpty)
    }

    @Test("idle stacks are empty and keyed")
    func idle() {
        let stack = OpStack.idle(key: "home")
        #expect(stack.key == "home")
        #expect(stack.ops.isEmpty)
        #expect(stack.scheduledOpsCount == 0)
    }

    @Test("an op reports whether it is resolved or failed, and its error")
    func opStatus() {
        var op = Op.starting("load")
        #expect(op.status == .ongoing)
        #expect(op.isProgressCountable)
        #expect(!op.isResolved && !op.isFailed && op.error == nil)

        op.status = .pending
        #expect(!op.isResolved)

        op.status = .completed
        #expect(op.isResolved && !op.isFailed && op.error == nil)

        let error = OpError(message: "boom")
        op.status = .failed(error)
        #expect(op.isResolved && op.isFailed && op.error == error)
        #expect(error.recoverable == false)
    }
}
