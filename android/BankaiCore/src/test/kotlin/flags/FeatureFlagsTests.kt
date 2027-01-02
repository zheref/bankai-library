package flags

import io.zheref.bankai.core.flags.FeatureFlag
import io.zheref.bankai.core.flags.FeatureFlagAssignment
import io.zheref.bankai.core.flags.FeatureFlagService
import io.zheref.bankai.core.flags.FeatureFlagState
import io.zheref.bankai.core.flags.InMemoryFeatureFlagService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeatureFlagsTests {

    private val darkMode = FeatureFlag("dark-mode")

    @Test
    fun testFlagsWithTheSameNameAreTheSameFlag() {
        assertEquals(FeatureFlag("dark-mode"), darkMode)
        assertEquals(FeatureFlag("dark-mode").hashCode(), darkMode.hashCode())
    }

    @Test
    fun testSeedsStatesFromAssignments() {
        val service = InMemoryFeatureFlagService(
            listOf(FeatureFlagAssignment(darkMode, FeatureFlagState.DISABLED))
        )

        assertEquals(FeatureFlagState.DISABLED, service.state(darkMode))
        assertNull(service.state(FeatureFlag("unknown")))
    }

    @Test
    fun testResolverAnswersAtCallTime() {
        val service: FeatureFlagService = InMemoryFeatureFlagService(
            listOf(FeatureFlagAssignment(darkMode, FeatureFlagState.DISABLED))
        )
        val isDark = service.enabledResolver(darkMode)

        assertFalse(isDark())
        service.change(FeatureFlag("dark-mode"), FeatureFlagState.ENABLED)
        assertTrue(isDark())
        service.change(darkMode, FeatureFlagState.UNDETERMINED)
        assertFalse(isDark())
    }

    @Test
    fun testUnassignedFlagIsNotEnabled() {
        val service = InMemoryFeatureFlagService()
        assertFalse(service.enabledResolver(darkMode)())
    }

    @Test
    fun testListsAssignmentsInInsertionOrder() {
        val service = InMemoryFeatureFlagService()
        service.change(FeatureFlag("b"), FeatureFlagState.ENABLED)
        service.change(FeatureFlag("a"), FeatureFlagState.DISABLED)
        service.change(FeatureFlag("b"), FeatureFlagState.UNDETERMINED)

        assertEquals(
            listOf(
                FeatureFlagAssignment(FeatureFlag("b"), FeatureFlagState.UNDETERMINED),
                FeatureFlagAssignment(FeatureFlag("a"), FeatureFlagState.DISABLED),
            ),
            service.assignments()
        )
    }

}
