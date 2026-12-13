package dev.chralpha.pixelxsim.ui.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import dev.chralpha.pixelxsim.R
import kotlinx.serialization.Serializable

@Serializable
sealed interface Route : NavKey

@Serializable
data object OverviewRoute : Route

@Serializable
data object ActivityRoute : Route

@Serializable
data object SettingsRoute : Route

@Serializable
data class SimDetailRoute(
    val subId: Int,
) : Route

@Serializable
data object ConfirmSimsRoute : Route

enum class Tab(
    val route: Route,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
) {
    OVERVIEW(OverviewRoute, R.string.nav_overview, R.drawable.ic_dashboard, R.drawable.ic_dashboard_filled),
    ACTIVITY(ActivityRoute, R.string.nav_activity, R.drawable.ic_monitoring, R.drawable.ic_monitoring_filled),
    SETTINGS(SettingsRoute, R.string.nav_settings, R.drawable.ic_settings, R.drawable.ic_settings_filled),
}

/** Navigation requests screens can make; the shell owns the back stack. */
interface Navigator {
    fun openTab(tab: Tab)

    fun openSim(subId: Int)

    fun openConfirmSims()

    fun back()
}
