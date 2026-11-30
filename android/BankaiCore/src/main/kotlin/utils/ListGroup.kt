package io.zheref.bankai.core.utils

/**
 * An immutable, keyed group of elements, e.g. one section of a sectioned list.
 *
 * Two groups are equal when their [key]s and [elements] are equal; [title] and
 * [isTrimmed] are not compared, as in the Swift original.
 *
 * @property key The key that identifies this group uniquely. A [Printable] key names
 * the group with its [Printable.printableDescription]; any other key with `toString()`.
 * @property elements The elements held within this group.
 * @property isTrimmed Whether more elements are expected for this group than it holds.
 * @property title The title preferred for display. When `null`, [groupName] is used.
 */
public data class ListGroup<Key : Any, Element>(
    val key: Key,
    val elements: List<Element>,
    val isTrimmed: Boolean = false,
    val title: String? = null,
) {
    /** The group's unique id: its [key]. */
    val id: Key get() = key

    /** The number of elements in the group. */
    val size: Int get() = elements.size

    /** The key's printable description. */
    val groupName: String
        get() = (key as? Printable)?.printableDescription ?: key.toString()

    /** The [title] when set, otherwise the [groupName]. */
    val displayName: String get() = title ?: groupName

    /** Whether the group holds no elements. */
    public fun isEmpty(): Boolean = elements.isEmpty()

    /** The element at [index]; throws [IndexOutOfBoundsException] when out of bounds. */
    public operator fun get(index: Int): Element = elements[index]

    /** This group with [element] appended. */
    public fun appending(element: Element): ListGroup<Key, Element> =
        copy(elements = elements + element)

    /**
     * This group without the element at [index]; throws [IndexOutOfBoundsException]
     * when out of bounds.
     */
    public fun removingAt(index: Int): ListGroup<Key, Element> =
        copy(elements = elements.toMutableList().apply { removeAt(index) })

    /**
     * This group with the element at [index] replaced by [element]; throws
     * [IndexOutOfBoundsException] when out of bounds.
     */
    public fun replacing(index: Int, element: Element): ListGroup<Key, Element> =
        copy(elements = elements.toMutableList().apply { set(index, element) })

    override fun equals(other: Any?): Boolean =
        other is ListGroup<*, *> && key == other.key && elements == other.elements

    override fun hashCode(): Int = 31 * key.hashCode() + elements.hashCode()
}
