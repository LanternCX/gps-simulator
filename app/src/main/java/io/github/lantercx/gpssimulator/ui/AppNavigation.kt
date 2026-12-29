package io.github.lantercx.gpssimulator.ui

enum class RootTab {
    MAP,
    TRACKS
}

sealed interface AppDestination {
    data class Root(val tab: RootTab) : AppDestination
    data class TrackDetail(val trackId: String) : AppDestination
    data class TrackEditor(val trackId: String? = null) : AppDestination
    data object Settings : AppDestination
    data object SelfCheck : AppDestination
    data object ModuleHelp : AppDestination
    data object AboutLimits : AppDestination
}

/**
 * Pure navigation stack manager for clean, predictable back-stack behavior.
 */
class AppNavigator(initialTab: RootTab = RootTab.MAP) {
    private val backStack = ArrayDeque<AppDestination>().apply {
        addLast(AppDestination.Root(initialTab))
    }

    val current: AppDestination
        get() = backStack.last()

    val canNavigateBack: Boolean
        get() = backStack.size > 1

    fun selectRootTab(tab: RootTab): AppDestination {
        backStack.clear()
        val dest = AppDestination.Root(tab)
        backStack.addLast(dest)
        return dest
    }

    fun navigateTo(destination: AppDestination): AppDestination {
        if (backStack.lastOrNull() != destination) {
            backStack.addLast(destination)
        }
        return current
    }

    fun replaceTop(destination: AppDestination): AppDestination {
        if (backStack.size > 1) {
            backStack.removeLast()
        }
        if (backStack.lastOrNull() != destination) {
            backStack.addLast(destination)
        }
        return current
    }

    fun navigateBack(): AppDestination? {
        if (backStack.size <= 1) return null
        backStack.removeLast()
        return current
    }
}
