package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.MainTab
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultIndigo

@Composable
fun VaultBottomBar(
    selectedTab: MainTab,
    activeUploadCount: Int,
    onSelectTab: (MainTab) -> Unit,
    onOpenUpload: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors

    Surface(
        modifier = modifier
            .fillMaxWidth(),
        color = colors.glassSurfaceStrong,
        tonalElevation = 8.dp,
        shadowElevation = 16.dp,
        border = BorderStroke(1.dp, colors.glassBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            BottomNavTabItem(
                label = stringResource(id = R.string.nav_home),
                selected = selectedTab == MainTab.HOME,
                selectedIcon = Icons.Rounded.Home,
                unselectedIcon = Icons.Outlined.Home,
                onClick = { onSelectTab(MainTab.HOME) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("nav_tab_home")
            )
            BottomNavTabItem(
                label = stringResource(id = R.string.nav_files),
                selected = selectedTab == MainTab.FILES,
                selectedIcon = Icons.Rounded.Folder,
                unselectedIcon = Icons.Outlined.Folder,
                onClick = { onSelectTab(MainTab.FILES) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("nav_tab_files")
            )

            // Big center + Upload button
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                BadgedBox(
                    badge = {
                        if (activeUploadCount > 0) {
                            Badge(
                                containerColor = colors.success,
                                contentColor = Color.White
                            ) {
                                Text(text = activeUploadCount.toString())
                            }
                        }
                    }
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .shadow(
                                elevation = 12.dp,
                                shape = CircleShape,
                                ambientColor = VaultIndigo,
                                spotColor = VaultCyan
                            )
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(VaultIndigo, VaultCyan)))
                            .clickable(
                                role = Role.Button,
                                onClick = onOpenUpload
                            )
                            .testTag("nav_upload_fab"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(id = R.string.nav_upload),
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
            }

            BottomNavTabItem(
                label = stringResource(id = R.string.nav_shared),
                selected = selectedTab == MainTab.SHARED,
                selectedIcon = Icons.Rounded.Link,
                unselectedIcon = Icons.Outlined.Link,
                onClick = { onSelectTab(MainTab.SHARED) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("nav_tab_shared")
            )
            BottomNavTabItem(
                label = stringResource(id = R.string.nav_settings),
                selected = selectedTab == MainTab.SETTINGS,
                selectedIcon = Icons.Rounded.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                onClick = { onSelectTab(MainTab.SETTINGS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("nav_tab_settings")
            )
        }
    }
}

@Composable
fun VaultNavigationRail(
    selectedTab: MainTab,
    activeUploadCount: Int,
    onSelectTab: (MainTab) -> Unit,
    onOpenUpload: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors
    Surface(
        modifier = modifier.fillMaxHeight(),
        color = colors.glassSurfaceStrong,
        border = BorderStroke(1.dp, colors.glassBorder)
    ) {
        Column(
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SkyVaultLogoCanvas(
                progress = 1f,
                modifier = Modifier.size(36.dp),
                strokeWidthDp = 2.6.dp
            )
            Spacer(modifier = Modifier.height(6.dp))
            BadgedBox(
                badge = {
                    if (activeUploadCount > 0) {
                        Badge(containerColor = colors.success, contentColor = Color.White) {
                            Text(text = activeUploadCount.toString())
                        }
                    }
                }
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(VaultIndigo, VaultCyan)))
                        .clickable(role = Role.Button, onClick = onOpenUpload)
                        .testTag("rail_upload_fab"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(id = R.string.nav_upload),
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            BottomNavTabItem(
                label = stringResource(id = R.string.nav_home),
                selected = selectedTab == MainTab.HOME,
                selectedIcon = Icons.Rounded.Home,
                unselectedIcon = Icons.Outlined.Home,
                onClick = { onSelectTab(MainTab.HOME) }
            )
            BottomNavTabItem(
                label = stringResource(id = R.string.nav_files),
                selected = selectedTab == MainTab.FILES,
                selectedIcon = Icons.Rounded.Folder,
                unselectedIcon = Icons.Outlined.Folder,
                onClick = { onSelectTab(MainTab.FILES) }
            )
            BottomNavTabItem(
                label = stringResource(id = R.string.nav_shared),
                selected = selectedTab == MainTab.SHARED,
                selectedIcon = Icons.Rounded.Link,
                unselectedIcon = Icons.Outlined.Link,
                onClick = { onSelectTab(MainTab.SHARED) }
            )
            BottomNavTabItem(
                label = stringResource(id = R.string.nav_settings),
                selected = selectedTab == MainTab.SETTINGS,
                selectedIcon = Icons.Rounded.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                onClick = { onSelectTab(MainTab.SETTINGS) }
            )
        }
    }
}

@Composable
private fun BottomNavTabItem(
    label: String,
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors
    val activeColor = MaterialTheme.colorScheme.primary
    val tint = if (selected) activeColor else colors.mutedText

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                role = Role.Tab,
                onClick = onClick
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (selected) activeColor.copy(alpha = 0.16f) else Color.Transparent)
                .padding(horizontal = 14.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (selected) selectedIcon else unselectedIcon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = tint,
            maxLines = 1
        )
    }
}
