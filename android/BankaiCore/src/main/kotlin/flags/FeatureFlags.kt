package io.zheref.bankai.core.flags

/**
 * The resolved state of a [FeatureFlag].
 */
public enum class FeatureFlagState {
    ENABLED,
    DISABLED,
    UNDETERMINED,
}

/**
 * A named feature flag. Two flags are the same flag when their names are equal.
 */
public data class FeatureFlag(val name: String)

/**
 * A [FeatureFlag] together with the [state] assigned to it.
 */
public data class FeatureFlagAssignment(
    val flag: FeatureFlag,
    val state: FeatureFlagState,
)

/**
 * Reads and changes feature flag states.
 */
public interface FeatureFlagService {

    /**
     * Returns a function that answers, each time it is called, whether [flag] is
     * [FeatureFlagState.ENABLED] at that moment.
     */
    public fun enabledResolver(flag: FeatureFlag): () -> Boolean

    /**
     * The current state of [flag], or `null` when nothing is assigned to it.
     */
    public fun state(flag: FeatureFlag): FeatureFlagState?

    /**
     * Changes the state of [flag] to [state].
     */
    public fun change(flag: FeatureFlag, state: FeatureFlagState)
}

/**
 * A [FeatureFlagService] held in memory, seeded from [assignments]. Useful as a default
 * and in tests; persistent services implement the same interface.
 *
 * Safe to use from several threads.
 */
public class InMemoryFeatureFlagService(
    assignments: Iterable<FeatureFlagAssignment> = emptyList(),
) : FeatureFlagService {

    private val states = LinkedHashMap<FeatureFlag, FeatureFlagState>()

    init {
        for ((flag, state) in assignments) {
            states[flag] = state
        }
    }

    override fun enabledResolver(flag: FeatureFlag): () -> Boolean =
        { state(flag) == FeatureFlagState.ENABLED }

    override fun state(flag: FeatureFlag): FeatureFlagState? =
        synchronized(states) { states[flag] }

    override fun change(flag: FeatureFlag, state: FeatureFlagState) {
        synchronized(states) { states[flag] = state }
    }

    /**
     * Every assignment currently held, in the order each flag was first assigned.
     */
    public fun assignments(): List<FeatureFlagAssignment> =
        synchronized(states) { states.map { (flag, state) -> FeatureFlagAssignment(flag, state) } }
}
