package io.zheref.bankai.core.utils

/**
 * Returns a new list with the elements of all lists passed as parameter in
 * the order they were passed.
 * @param lists A variadic series of lists to mixed into a single list.
 * @return A new list with the elements of all lists in order.
 */
public fun <T> listMixing(vararg lists: List<T>): List<T> {
    val totalList = mutableListOf<T>()
    for (list in lists) {
        totalList.addAll(list)
    }
    return totalList
}

/**
 * Returns a new list with the original elements of the collection plus
 * the elements of the list passed as parameter appended at the end.
 * @param list The list which elements should be appended at the very end
 * of the current collection.
 * @return A new reference to a new list with the elements of both arrays.
 */
public fun <T> List<T>.plusElementsOf(list: List<T>): List<T> {
    val newList = mutableListOf<T>()
    newList.addAll(this)
    newList.addAll(list)
    return newList
}

/**
 * Returns the first [n] elements, all of them when there are fewer, and an empty list
 * when [n] is zero or negative (where [take] would throw).
 */
public fun <T> List<T>.first(n: Int): List<T> =
    if (n <= 0) emptyList() else take(n)

/**
 * The two sides of a [bisect]: the elements that matched the predicate and those that
 * did not, each in their original order.
 */
public data class Bisection<out T>(
    val matching: List<T>,
    val nonMatching: List<T>,
)

/**
 * Splits the elements by [predicate], keeping their order on each side. Like the
 * standard `partition`, with the sides named.
 */
public inline fun <T> Iterable<T>.bisect(predicate: (T) -> Boolean): Bisection<T> {
    val (matching, nonMatching) = partition(predicate)
    return Bisection(matching, nonMatching)
}
