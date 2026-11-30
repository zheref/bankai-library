//
//  FeatureFlagsTests.swift
//  BankaiCoreTests
//

import Foundation
import Testing
@testable import BankaiCore

/// A minimal in-memory service, the shape js/src/featureFlags.ts ships.
private struct InMemoryFeatureFlagService: FeatureFlagService {
    var assignments: [FeatureFlag: FeatureFlagState]

    func enabledResolver(_ featureFlag: FeatureFlag) -> () -> Bool {
        let state = assignments[featureFlag]
        return { state == .enabled }
    }

    func state(for featureFlag: FeatureFlag) -> FeatureFlagState? {
        assignments[featureFlag]
    }

    mutating func change(ff featureFlag: FeatureFlag, to state: FeatureFlagState) {
        assignments[featureFlag] = state
    }
}

struct FeatureFlagsTests {

    @Test("flags are equal and hash by name")
    func flagIdentity() {
        #expect(FeatureFlag(name: "dark-mode") == FeatureFlag(name: "dark-mode"))
        #expect(FeatureFlag(name: "dark-mode") != FeatureFlag(name: "beta"))
        #expect(Set([FeatureFlag(name: "a"), FeatureFlag(name: "a")]).count == 1)
    }

    @Test("an assignment's state can change; its flag cannot")
    func assignmentState() {
        var assignment = FeatureFlagAssignment(flag: FeatureFlag(name: "dark-mode"), state: .undetermined)
        assignment.state = .enabled
        #expect(assignment.state == .enabled)
        #expect(assignment.flag.name == "dark-mode")
    }

    @Test("assignments round-trip through JSON")
    func codable() throws {
        let assignments = [
            FeatureFlagAssignment(flag: FeatureFlag(name: "a"), state: .enabled),
            FeatureFlagAssignment(flag: FeatureFlag(name: "b"), state: .disabled),
            FeatureFlagAssignment(flag: FeatureFlag(name: "c"), state: .undetermined),
        ]
        let data = try JSONEncoder().encode(assignments)
        #expect(try JSONDecoder().decode([FeatureFlagAssignment].self, from: data) == assignments)
    }

    @Test("a service resolves, changes and reports unknown flags as nil")
    func service() {
        let dark = FeatureFlag(name: "dark-mode")
        var service = InMemoryFeatureFlagService(assignments: [dark: .disabled])
        #expect(service.enabledResolver(dark)() == false)
        service.change(ff: dark, to: .enabled)
        #expect(service.enabledResolver(dark)() == true)
        #expect(service.state(for: dark) == .enabled)
        #expect(service.state(for: FeatureFlag(name: "unknown")) == nil)
    }
}
