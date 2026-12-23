package dev.idev

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

// When split-screen leaves too little height for the bottom bar, keep the same
// destinations available without taking up another row of the tool viewport.
@Composable
internal fun ShellDestinationMenu(page: Int, navigate: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Rounded.Menu, contentDescription = "Navigate to")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            destinations.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.title) },
                    leadingIcon = { Icon(item.icon, contentDescription = null) },
                    onClick = {
                        expanded = false
                        navigate(item.id)
                    },
                    enabled = item.id != page,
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
    content: @Composable ColumnScope.(compactNavigation: Boolean) -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val size = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val width = with(density) { size.width.toDp() }
    val height = with(density) { size.height.toDp() }
    val rail = width >= 720.dp || (width >= 540.dp && height < 480.dp)
    val keyboard = WindowInsets.ime.getBottom(density) > 0
    val bottom = showNavigation && !rail && !keyboard && height >= 480.dp
    Row(Modifier.fillMaxSize()) {
        if (showNavigation && rail) ShellNavigation(page, true, navigate)
        val bottomInset = if (showNavigation && !bottom) {
            Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
        } else Modifier
        Column(Modifier.weight(1f).fillMaxHeight().then(bottomInset)) {
            content(showNavigation && !rail && !bottom && !keyboard)
            if (bottom) ShellNavigation(page, false, navigate)
        }
    }
}
