//
//  String+Extensions.swift
//  BankaiCore
//
//  Ported from the Kotlin `utils/Strings.kt` and js/src/strings.ts.
//

extension String {

    /// Lower-cases the first character only: `"ToDo"` becomes `"toDo"`, `"QA"` becomes
    /// `"qA"`. The rest of the string is left as it is.
    public func camelCase() -> String {
        guard let first else { return self }
        return first.lowercased() + dropFirst()
    }

    /// A random string of `length` lower-case ASCII letters (`a` to `z`); empty when
    /// `length` is zero or negative. Not cryptographically secure: use ``randomUUID`` for
    /// identifiers.
    public static func random(length: Int = 11) -> String {
        var generator = SystemRandomNumberGenerator()
        return random(length: length, using: &generator)
    }

    /// A random string of `length` lower-case ASCII letters, drawn from `generator`.
    public static func random<Generator: RandomNumberGenerator>(
        length: Int = 11,
        using generator: inout Generator
    ) -> String {
        let letters = Array("abcdefghijklmnopqrstuvwxyz")
        var result = ""
        for _ in 0..<Swift.max(0, length) {
            result.append(letters.randomElement(using: &generator)!)
        }
        return result
    }
}
