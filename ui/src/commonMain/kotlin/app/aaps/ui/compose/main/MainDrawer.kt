package app.aaps.ui.compose.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.compose.LocalAppIcon
import app.aaps.core.ui.compose.icons.IcSettingsOff
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.navigation.description
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.compose.stringResourceOrNull

@Composable
fun MainDrawer(
    /**
     * The drawer's state. With it the sheet closes the drawer on Back. Without it nothing took Back while
     * the drawer was open, and Back left the app.
     */
    drawerState: DrawerState,
    versionName: String,
    onNavigate: (NavigationRequest) -> Unit,
    isTreatmentsEnabled: Boolean,
    /** Simple mode shows a crossed gear on Settings. */
    isSimpleMode: Boolean,
    /** False on iOS, where the app may not close itself. See `MainViewModel.showExit`. */
    showExit: Boolean,
    /** The search field, always above the menu items. */
    searchBar: @Composable () -> Unit,
    /** The search results, in the place of the menu items while a search is open. Null shows the items. */
    searchResults: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier
) {
    ModalDrawerSheet(
        drawerState = drawerState,
        modifier = modifier.width(320.dp)
    ) {
        BoxWithConstraints {
            // A phone in landscape has no room for the name above the search field and the items
            val showName = maxHeight >= NAME_MIN_HEIGHT
            Column(modifier = Modifier.fillMaxSize()) {
                Spacer(modifier = Modifier.height(16.dp))

                if (showName) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
                    ) {
                        LocalAppIcon.current(Modifier.size(40.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "AAPS $versionName",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Box(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { searchBar() }

                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                if (searchResults != null) {
                    // Above the keyboard, so the last results can be reached while typing
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .imePadding()
                    ) { searchResults() }
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Spacer(modifier = Modifier.height(8.dp))

                        DrawerMenuItem(ElementType.TREATMENTS, enabled = isTreatmentsEnabled) { onNavigate(NavigationRequest.Element(ElementType.TREATMENTS)) }
                        DrawerMenuItem(ElementType.HISTORY_BROWSER) { onNavigate(NavigationRequest.Element(ElementType.HISTORY_BROWSER)) }
                        DrawerMenuItem(ElementType.STATISTICS) { onNavigate(NavigationRequest.Element(ElementType.STATISTICS)) }
                        DrawerMenuItem(ElementType.PROFILE_HELPER) { onNavigate(NavigationRequest.Element(ElementType.PROFILE_HELPER)) }
                        DrawerMenuItem(ElementType.MAINTENANCE) { onNavigate(NavigationRequest.Element(ElementType.MAINTENANCE)) }
                        DrawerMenuItem(ElementType.SETUP_WIZARD) { onNavigate(NavigationRequest.Element(ElementType.SETUP_WIZARD)) }
                        DrawerMenuItem(ElementType.CONFIGURATION) { onNavigate(NavigationRequest.Element(ElementType.CONFIGURATION)) }
                        DrawerMenuItem(
                            ElementType.SETTINGS,
                            icon = if (isSimpleMode) IcSettingsOff else ElementType.SETTINGS.icon()
                        ) { onNavigate(NavigationRequest.Element(ElementType.SETTINGS)) }
                    }

                    // Bottom section with About and Exit
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Spacer(modifier = Modifier.height(8.dp))

                    DrawerMenuItem(ElementType.ABOUT) { onNavigate(NavigationRequest.Element(ElementType.ABOUT)) }
                    if (showExit) DrawerMenuItem(ElementType.EXIT) { onNavigate(NavigationRequest.Element(ElementType.EXIT)) }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

/** Below this height the menu leaves out the app's name. */
private val NAME_MIN_HEIGHT = 480.dp

/** DrawerMenuItem that derives icon, label, and description from [ElementType]. */
@Composable
private fun DrawerMenuItem(
    elementType: ElementType,
    enabled: Boolean = true,
    icon: ImageVector = elementType.icon(),
    onClick: () -> Unit
) {
    val desc = elementType.description()
    DrawerMenuItem(
        icon = icon,
        label = (stringResourceOrNull(elementType.label()) ?: ""),
        description = stringResourceOrNull(desc),
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun DrawerMenuItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    description: String? = null,
    enabled: Boolean = true,
) {
    val iconPainter = icon?.let { rememberVectorPainter(it) }
        ?: error("DrawerMenuItem requires an icon")
    val tint = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val textColor = if (enabled) MaterialTheme.colorScheme.onSurface
    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = if (description != null) 8.dp else 12.dp)
    ) {
        Icon(
            painter = iconPainter,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = textColor
            )
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = tint
                )
            }
        }
    }
}
