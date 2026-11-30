package io.zheref.bankai.core.utils

/**
 * A value with a human-readable description meant for display, kept separate from
 * `toString()`, which is free to stay a debugging representation.
 *
 * [ListGroup] uses it to name groups keyed by such a value.
 */
public interface Printable {
    public val printableDescription: String
}
