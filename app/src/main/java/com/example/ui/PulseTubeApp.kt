package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.screens.download.DownloadScreen
import com.example.ui.screens.library.LibraryScreen
import com.example.ui.screens.player.EqualizerDialog
import com.example.ui.screens.player.FullPlayerView
import com.example.ui.screens.player.MiniPlayerBar
import com.example.ui.screens.queue.QueueScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.stats.StatsScreen
import com.example.ui.theme.CrimsonPrimary
import com.example.ui.theme.MyApplicationTheme

@Composable
fun PulseTubeApp(viewModel: MainViewModel) {
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val isEqualizerOpen by viewModel.isEqualizerOpen.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val activeTasks by viewModel.activeTasks.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()

    val isDark = when (appSettings.darkThemeMode) {
        "DARK" -> true
        "LIGHT" -> false
        else -> isSystemInDarkTheme()
    }

    MyApplicationTheme(darkTheme = isDark) {
        BackHandler(enabled = currentScreen != AppNavScreen.DOWNLOAD && !isPlayerExpanded && !isEqualizerOpen) {
            viewModel.setScreen(AppNavScreen.DOWNLOAD)
        }

        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                bottomBar = {
                    Column {
                        // Mini player floating above bottom nav if media is active & full player is not expanded
                        if (playerState.currentMedia != null && !isPlayerExpanded) {
                            MiniPlayerBar(
                                viewModel = viewModel,
                                onExpand = { viewModel.setPlayerExpanded(true) }
                            )
                        }

                        // Bottom Navigation Bar
                        NavigationBar(
                            modifier = Modifier.testTag("main_bottom_nav")
                        ) {
                            NavigationBarItem(
                                selected = currentScreen == AppNavScreen.DOWNLOAD,
                                onClick = { viewModel.setScreen(AppNavScreen.DOWNLOAD) },
                                icon = { Icon(Icons.Default.Explore, contentDescription = "Explore YouTube") },
                                label = { Text("Explore", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CrimsonPrimary,
                                    selectedTextColor = CrimsonPrimary,
                                    indicatorColor = CrimsonPrimary.copy(alpha = 0.15f)
                                )
                            )

                            NavigationBarItem(
                                selected = currentScreen == AppNavScreen.QUEUE,
                                onClick = { viewModel.setScreen(AppNavScreen.QUEUE) },
                                icon = {
                                    if (activeTasks.isNotEmpty()) {
                                        BadgedBox(
                                            badge = {
                                                Badge(containerColor = CrimsonPrimary) {
                                                    Text("${activeTasks.size}", color = Color.White)
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.FormatListBulleted, contentDescription = "Queue")
                                        }
                                    } else {
                                        Icon(Icons.Default.FormatListBulleted, contentDescription = "Queue")
                                    }
                                },
                                label = { Text("Queue", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CrimsonPrimary,
                                    selectedTextColor = CrimsonPrimary,
                                    indicatorColor = CrimsonPrimary.copy(alpha = 0.15f)
                                )
                            )

                            NavigationBarItem(
                                selected = currentScreen == AppNavScreen.LIBRARY,
                                onClick = { viewModel.setScreen(AppNavScreen.LIBRARY) },
                                icon = { Icon(Icons.Default.LibraryMusic, contentDescription = "Library") },
                                label = { Text("Library", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CrimsonPrimary,
                                    selectedTextColor = CrimsonPrimary,
                                    indicatorColor = CrimsonPrimary.copy(alpha = 0.15f)
                                )
                            )

                            NavigationBarItem(
                                selected = currentScreen == AppNavScreen.STATS,
                                onClick = { viewModel.setScreen(AppNavScreen.STATS) },
                                icon = { Icon(Icons.Default.BarChart, contentDescription = "Statistics") },
                                label = { Text("Stats", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CrimsonPrimary,
                                    selectedTextColor = CrimsonPrimary,
                                    indicatorColor = CrimsonPrimary.copy(alpha = 0.15f)
                                )
                            )

                            NavigationBarItem(
                                selected = currentScreen == AppNavScreen.SETTINGS,
                                onClick = { viewModel.setScreen(AppNavScreen.SETTINGS) },
                                icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                                label = { Text("Settings", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CrimsonPrimary,
                                    selectedTextColor = CrimsonPrimary,
                                    indicatorColor = CrimsonPrimary.copy(alpha = 0.15f)
                                )
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (currentScreen) {
                        AppNavScreen.DOWNLOAD -> DownloadScreen(viewModel = viewModel)
                        AppNavScreen.QUEUE -> QueueScreen(viewModel = viewModel)
                        AppNavScreen.LIBRARY -> LibraryScreen(viewModel = viewModel)
                        AppNavScreen.STATS -> StatsScreen(viewModel = viewModel)
                        AppNavScreen.SETTINGS -> SettingsScreen(viewModel = viewModel)
                    }
                }
            }

            // Full Screen Now Playing overlay
            AnimatedVisibility(
                visible = isPlayerExpanded,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it })
            ) {
                FullPlayerView(
                    viewModel = viewModel,
                    onCollapse = { viewModel.setPlayerExpanded(false) }
                )
            }

            // Equalizer Dialog
            if (isEqualizerOpen) {
                EqualizerDialog(
                    viewModel = viewModel,
                    onDismiss = { viewModel.setEqualizerOpen(false) }
                )
            }
        }
    }
}
