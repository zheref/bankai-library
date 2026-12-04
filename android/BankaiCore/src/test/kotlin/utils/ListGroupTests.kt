package utils

import io.zheref.bankai.core.utils.ListGroup
import io.zheref.bankai.core.utils.Printable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ListGroupTests {

    private data class Week(val number: Int) : Printable {
        override val printableDescription: String get() = "Week $number"
    }

    @Test
    fun testNamesGroups() {
        val group = ListGroup("today", listOf("a", "b"), title = "Today")

        assertEquals("today", group.id)
        assertEquals("today", group.groupName)
        assertEquals("Today", group.displayName)
        assertEquals("today", ListGroup("today", listOf("a")).displayName)
        assertFalse(group.isTrimmed)
    }

    @Test
    fun testPrintableKeysDescribeThemselves() {
        val group = ListGroup(Week(1), emptyList<Int>())

        assertEquals("Week 1", group.groupName)
        assertEquals("Week 1", group.displayName)
        assertTrue(group.isEmpty())
        assertEquals(0, group.size)
    }

    @Test
    fun testOtherKeysUseToString() {
        assertEquals("42", ListGroup(42, listOf("x")).groupName)
    }

    @Test
    fun testReadsAndRewritesElements() {
        val group = ListGroup("today", listOf("a", "b"))

        assertEquals("b", group[1])
        assertEquals(listOf("a", "b", "c"), group.appending("c").elements)
        assertEquals(listOf("b"), group.removingAt(0).elements)
        assertEquals(listOf("a", "z"), group.replacing(1, "z").elements)
        assertEquals(listOf("a", "b"), group.elements)
        assertFailsWith<IndexOutOfBoundsException> { group.removingAt(9) }
        assertFailsWith<IndexOutOfBoundsException> { group.replacing(-1, "z") }
    }

    @Test
    fun testKeepsKeyTitleAndTrimmingWhenRewritten() {
        val group = ListGroup("today", listOf("a"), isTrimmed = true, title = "Today")
        val appended = group.appending("b")

        assertEquals("Today", appended.title)
        assertTrue(appended.isTrimmed)
    }

    @Test
    fun testEqualityIsStructuralOverEveryProperty() {
        val group = ListGroup("today", listOf("b", "c"), isTrimmed = true, title = "Today")

        assertEquals(ListGroup("today", listOf("b", "c"), isTrimmed = true, title = "Today"), group)
        assertEquals(ListGroup("today", listOf("b", "c"), isTrimmed = true, title = "Today").hashCode(), group.hashCode())
        assertNotEquals(group.copy(title = "Now"), group)
        assertNotEquals(group.copy(isTrimmed = false), group)
        assertNotEquals(ListGroup("tomorrow", listOf("b", "c"), isTrimmed = true, title = "Today"), group)
    }

    // The Swift and TypeScript groups compare key and elements only; that comparison is
    // kept under its own name.
    @Test
    fun testHasSameContentAsComparesKeyAndElementsOnly() {
        val group = ListGroup("today", listOf("b", "c"), isTrimmed = true, title = "Today")

        assertTrue(group.hasSameContentAs(ListGroup("today", listOf("b", "c"))))
        assertFalse(group.hasSameContentAs(ListGroup("tomorrow", listOf("b", "c"))))
        assertFalse(group.hasSameContentAs(ListGroup("today", listOf("c", "b"))))
    }

    @Test
    fun testAStateFlowDeliversATitleOnlyChange() {
        val state = MutableStateFlow(ListGroup("today", listOf("a"), title = "Today"))

        state.value = state.value.copy(title = "Now")

        assertEquals("Now", state.value.title)
    }

}
