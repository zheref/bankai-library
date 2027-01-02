package utils

import org.junit.Assert
import kotlin.test.Test
import io.zheref.bankai.core.utils.Bisection
import io.zheref.bankai.core.utils.bisect
import io.zheref.bankai.core.utils.first
import io.zheref.bankai.core.utils.listMixing
import io.zheref.bankai.core.utils.plusElementsOf

class CollectionTests {

    @Test
    fun testListMixing() {
        // Given
        val list1 = listOf(1, 2, 3)
        val list2 = listOf(4, 5, 6)
        val list3 = listOf(7, 8, 9)

        // When
        val mixedList = listMixing(list1, list2, list3)

        // Then
        Assert.assertEquals(
            list1.size + list2.size + list3.size,
            mixedList.size
        )
        Assert.assertArrayEquals(
            list1
                .plusElementsOf(list2)
                .plusElementsOf(list3)
                .toTypedArray(),
            mixedList.toTypedArray()
        )
    }

    @Test
    fun testListMixingWithRepeatedElements() {
        // Given
        val list1 = listOf(1, 2, 3)
        val list2 = listOf(4, 5, 6)
        val list3 = listOf(5, 6, 7)

        // When
        val mixedList = listMixing(list1, list2, list3)

        // Then (repeated elements should not make a difference)
        Assert.assertEquals(
            list1.size + list2.size + list3.size,
            mixedList.size
        )
        Assert.assertArrayEquals(
            list1
                .plusElementsOf(list2)
                .plusElementsOf(list3)
                .toTypedArray(),
            mixedList.toTypedArray()
        )
    }

    @Test
    fun testFirstN() {
        val list = listOf(1, 2, 3)

        Assert.assertEquals(listOf(1, 2), list.first(2))
        Assert.assertEquals(listOf(1, 2, 3), list.first(3))
        Assert.assertEquals(listOf(1, 2, 3), list.first(5))
        Assert.assertEquals(emptyList<Int>(), list.first(0))
        Assert.assertEquals(emptyList<Int>(), list.first(-1))
    }

    @Test
    fun testBisect() {
        val bisection = listOf(1, 2, 3, 4, 5).bisect { it % 2 == 0 }

        Assert.assertEquals(listOf(2, 4), bisection.matching)
        Assert.assertEquals(listOf(1, 3, 5), bisection.nonMatching)
        Assert.assertEquals(Bisection(emptyList(), emptyList<Int>()), emptyList<Int>().bisect { true })
    }

    @Test
    fun testPlusElementsOf() {
        // Given
        val list1 = listOf(1, 2, 3)
        val list2 = listOf(4, 5, 6)

        // When
        val addedList = list1.plusElementsOf(list2)

        // Then
        Assert.assertEquals(list1.size + list2.size, addedList.size)
        Assert.assertArrayEquals(
            arrayOf(*list1.toTypedArray(), *list2.toTypedArray()),
            addedList.toTypedArray()
        )
    }

}