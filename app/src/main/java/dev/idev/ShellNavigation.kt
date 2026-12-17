package dev.idev

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

private data class Destination(val id: Int, val title: String, val icon: ImageVector)

private val destinations = listOf(
    Destination(-1, "Home", Icons.Rounded.Dashboard),
    Destination(6, "GPS", Icons.Rounded.Map),
    Destination(7, "Screen", Icons.Rounded.ScreenShare),
    Destination(8, "Files", Icons.Rounded.Folder),
)

@Composable
internal fun ShellNavigation(page: Int, rail: Boolean, navigate: (Int) -> Unit) {
    val current = destinations.firstOrNull { it.id == page } ?: destinations.first()
    if (rail) {
        NavigationRail(containerColor = Panel) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                destinations.forEach { item ->
                    NavigationRailItem(
                        selected = current == item,
                        onClick = { navigate(item.id) },
                        icon = { Icon(item.icon, null) },
                        label = { Text(item.title) },
                    )
                }
            }
        }
    } else {
        NavigationBar(containerColor = Panel, tonalElevation = 0.dp) {
            destinations.forEach { item ->
                NavigationBarItem(
                    selected = current == item,
                    onClick = { navigate(item.id) },
                    icon = { Icon(item.icon, null) },
                    label = { Text(item.title) },
                )
            }
        }
    }
}

@Composable
internal fun ShellFrame(
    page: Int,
    showNavigation: Boolean,
    navigate: (Int) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val rail = config.screenWidthDp >= 720 ||
        (config.screenWidthDp >= 540 && config.screenHeightDp < 480)
    val keyboard = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val bottom = showNavigation && !rail && !keyboard && config.screenHeightDp >= 480
    Row(Modifier.fillMaxSize()) {
        if (showNavigation && rail) ShellNavigation(page, true, navigate)
        val bottomInset = if (showNavigation && !bottom) {
            Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
        } else Modifier
        Column(Modifier.weight(1f).fillMaxHeight().then(bottomInset)) {
            content()
            if (bottom) ShellNavigation(page, false, navigate)
        }
    }
}
