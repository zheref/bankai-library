//
//  ZBinding.swift
//  BankaiCore
//
//  Ported from the Kotlin `parity/Standard.kt` (`ZBinding`) and js/src/binding.ts.
//

/// A two-way binding: a getter and a setter over a value that lives somewhere else.
///
/// It is a plain value type with no SwiftUI dependency, so platform-agnostic code can
/// take a binding. It is named `ZBinding`, as in Kotlin, so that it never collides with
/// `SwiftUI.Binding` in a file that imports both.
public struct ZBinding<Value> {

    /// Reads the current value.
    public let get: () -> Value

    /// Writes a new value.
    public let set: (Value) -> Void

    /// A binding over caller-supplied accessors.
    public init(get: @escaping () -> Value, set: @escaping (Value) -> Void) {
        self.get = get
        self.set = set
    }

    /// The current value: `get()`.
    public var current: Value { self.get() }

    /// A binding that owns its value, starting at `initialValue`. Copies of the binding
    /// share that value.
    public static func create(_ initialValue: Value) -> ZBinding<Value> {
        let box = Box(initialValue)
        return ZBinding(get: { box.value }, set: { box.value = $0 })
    }

    /// A read-only binding: `set` does nothing.
    public static func constant(_ value: Value) -> ZBinding<Value> {
        ZBinding(get: { value }, set: { _ in })
    }

    private final class Box {
        var value: Value
        init(_ value: Value) { self.value = value }
    }
}
