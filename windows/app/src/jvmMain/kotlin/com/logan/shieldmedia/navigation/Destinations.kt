package com.logan.shieldmedia.navigation

import com.logan.shieldmedia.designsystem.ShieldIcons
import org.jetbrains.compose.resources.DrawableResource

/** One row in the side menu. [id] identifies the section; [target] is where it navigates. */
data class MenuEntry(val id: String, val label: String, val icon: DrawableResource, val target: String = id, /** A Plex library\'s key: right-click (long-press on a TV) scans it. */ val sectionKey: String? = null)

fun Destination.asEntry() = MenuEntry(route, label, icon)

enum class Destination(val route: String, val label: String, val icon: DrawableResource) {
    Home("home", "Home", ShieldIcons.Home),
    ForYou("for_you", "For You", ShieldIcons.Sparkles),
    LiveTv("live", "Live TV", ShieldIcons.Live),
    IptvVod("iptv_vod", "Movies & Series", ShieldIcons.Vod),
    Search("search", "Search", ShieldIcons.Search),
    Downloads("downloads", "Downloads", ShieldIcons.Download),
    Together("together", "Watch together", ShieldIcons.Together),
    Settings("settings", "Settings", ShieldIcons.Settings),
}
