package com.wyoroad.conditions.ui.navigation

import kotlinx.serialization.Serializable

sealed interface WyoRoadDestination {
    @Serializable
    data object RoadList : WyoRoadDestination

    @Serializable
    data object RoadMap : WyoRoadDestination

    @Serializable
    data object DriveMode : WyoRoadDestination

    @Serializable
    data object Cameras : WyoRoadDestination
}
