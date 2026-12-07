package com.wyoroad.conditions

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.wyoroad.conditions.ui.WyoRoadViewModel
import com.wyoroad.conditions.ui.components.WydotFooter
import com.wyoroad.conditions.ui.navigation.WyoRoadDestination
import com.wyoroad.conditions.ui.screens.CamerasAndSensorsScreen
import com.wyoroad.conditions.ui.screens.DriveModeScreen
import com.wyoroad.conditions.ui.screens.RoadListScreen
import com.wyoroad.conditions.ui.screens.RoadMapScreen
import com.wyoroad.conditions.ui.theme.WyoRoadTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: WyoRoadViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            WyoRoadTheme(darkTheme = uiState.isDarkTheme) {
                WyoRoadApp(viewModel = viewModel)
            }
        }
    }
}

private data class NavTabItem(
    val label: String,
    val destination: WyoRoadDestination,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WyoRoadApp(viewModel: WyoRoadViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val tabs = listOf(
        NavTabItem(
            label = "Trasa",
            destination = WyoRoadDestination.RoadList,
            selectedIcon = Icons.Filled.FormatListBulleted,
            unselectedIcon = Icons.Outlined.FormatListBulleted,
            testTag = "nav_tab_list"
        ),
        NavTabItem(
            label = "Mapa",
            destination = WyoRoadDestination.RoadMap,
            selectedIcon = Icons.Filled.Map,
            unselectedIcon = Icons.Outlined.Map,
            testTag = "nav_tab_map"
        ),
        NavTabItem(
            label = "Tryb jazdy",
            destination = WyoRoadDestination.DriveMode,
            selectedIcon = Icons.Filled.DirectionsCar,
            unselectedIcon = Icons.Outlined.DirectionsCar,
            testTag = "nav_tab_drive"
        ),
        NavTabItem(
            label = "Kamery",
            destination = WyoRoadDestination.Cameras,
            selectedIcon = Icons.Filled.PhotoCamera,
            unselectedIcon = Icons.Outlined.PhotoCamera,
            testTag = "nav_tab_cameras"
        )
    )

    fun navigateTo(dest: WyoRoadDestination) {
        navController.navigate(dest) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "Stan dróg Wyoming • VSL (mph)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = viewModel::toggleTheme,
                            modifier = Modifier.testTag("toggle_theme_button")
                        ) {
                            Icon(
                                imageVector = if (uiState.isDarkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                contentDescription = if (uiState.isDarkTheme) "Włącz jasny motyw" else "Włącz ciemny motyw"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                Column {
                    WydotFooter()
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            tabs.forEach { tab ->
                                val selected = currentDestination?.hasRoute(tab.destination::class) == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTo(tab.destination) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.destination::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(tab.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = WyoRoadDestination.RoadList,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<WyoRoadDestination.RoadList> {
                        RoadListScreen(
                            uiState = uiState,
                            onSelectRoute = viewModel::selectRoute,
                            onRefresh = { viewModel.refreshCurrentRoute(isAuto = false) },
                            onLocationPermissionResult = viewModel::onLocationPermissionResult,
                            onRefreshLocation = viewModel::refreshLocation,
                            onOpenMapForSegment = { seg ->
                                viewModel.selectSegment(seg.id)
                                navigateTo(WyoRoadDestination.RoadMap)
                            },
                            onOpenDriveForSegment = { seg ->
                                viewModel.selectSegment(seg.id)
                                navigateTo(WyoRoadDestination.DriveMode)
                            },
                            onDismissBanner = viewModel::clearBanner
                        )
                    }

                    composable<WyoRoadDestination.RoadMap> {
                        RoadMapScreen(
                            uiState = uiState,
                            onSelectRoute = viewModel::selectRoute,
                            onSelectSegment = viewModel::selectSegment,
                            onRefresh = { viewModel.refreshCurrentRoute(isAuto = false) },
                            onOpenDriveForSegment = { seg ->
                                viewModel.selectSegment(seg.id)
                                navigateTo(WyoRoadDestination.DriveMode)
                            }
                        )
                    }

                    composable<WyoRoadDestination.DriveMode> {
                        DriveModeScreen(
                            uiState = uiState,
                            onStepSegment = viewModel::stepDriveSegment,
                            onRefresh = { viewModel.refreshCurrentRoute(isAuto = false) },
                            onLocationPermissionResult = viewModel::onLocationPermissionResult,
                            onSnapToNearest = {
                                viewModel.refreshLocation()
                                uiState.nearestMatch?.let { viewModel.selectSegment(it.segmentId) }
                            }
                        )
                    }

                    composable<WyoRoadDestination.Cameras> {
                        CamerasAndSensorsScreen(
                            uiState = uiState,
                            onSelectRoute = viewModel::selectRoute,
                            onRefresh = { viewModel.refreshCurrentRoute(isAuto = false) }
                        )
                    }
                }
            }
        }
    }
}
