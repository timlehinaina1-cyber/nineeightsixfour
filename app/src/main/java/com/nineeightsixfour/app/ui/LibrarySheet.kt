package com.nineeightsixfour.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nineeightsixfour.app.storage.Bookmark
import com.nineeightsixfour.app.storage.HistoryEntry
import com.nineeightsixfour.app.ui.theme.ObsidianColors
import com.nineeightsixfour.app.ui.theme.ObsidianTextStyles
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibrarySheetContent(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    bookmarks: List<Bookmark>,
    history: List<HistoryEntry>,
    onNavigate: (String) -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Segmented monochrome pill switcher: Bookmarks | History
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(ObsidianColors.SurfaceContainerLow)
                .border(1.dp, ObsidianColors.OutlineVariant, CircleShape)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            LibraryTabPill(
                label = "Bookmarks (${bookmarks.size})",
                icon = Icons.Default.Star,
                selected = selectedTab == 0,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(0) }
            )
            LibraryTabPill(
                label = "History (${history.size})",
                icon = Icons.Default.History,
                selected = selectedTab == 1,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(1) }
            )
        }

        if (selectedTab == 0) {
            if (bookmarks.isEmpty()) {
                EmptyLibraryState(
                    message = "No bookmarks yet.\nTap the star in the address bar to save a page."
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(bookmarks, key = { it.url }) { item ->
                        LibraryItemCard(
                            title = item.title,
                            subtitle = item.url.removePrefix("https://").removePrefix("http://"),
                            onClick = { onNavigate(item.url) },
                            onDelete = { onRemoveBookmark(item.url) },
                            deleteContentDescription = "Delete bookmark"
                        )
                    }
                }
            }
        } else {
            if (history.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Pages",
                        style = MaterialTheme.typography.labelSmall,
                        color = ObsidianColors.OnSurfaceVariant
                    )
                    Surface(
                        onClick = onClearHistory,
                        shape = CircleShape,
                        color = ObsidianColors.SurfaceContainerHigh,
                        border = BorderStroke(1.dp, ObsidianColors.OutlineVariant)
                    ) {
                        Text(
                            text = "Clear History",
                            style = MaterialTheme.typography.labelSmall,
                            color = ObsidianColors.OnSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (history.isEmpty()) {
                EmptyLibraryState(message = "No browsing history yet.")
            } else {
                val timeFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(history, key = { it.url }) { entry ->
                        val cleanUrl = entry.url.removePrefix("https://").removePrefix("http://")
                        LibraryItemCard(
                            title = entry.title,
                            subtitle = "${timeFmt.format(Date(entry.visitedAt))} • $cleanUrl",
                            onClick = { onNavigate(entry.url) },
                            onDelete = { onRemoveHistory(entry.url) },
                            deleteContentDescription = "Remove from history"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTabPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = if (selected) ObsidianColors.Primary else ObsidianColors.SurfaceContainerLow
    val fg = if (selected) ObsidianColors.OnPrimary else ObsidianColors.OnSurfaceVariant

    Row(
        modifier = modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LibraryItemCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    deleteContentDescription: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ObsidianColors.SurfaceContainerHigh)
            .border(1.dp, ObsidianColors.OutlineVariant, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = ObsidianColors.OnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = ObsidianTextStyles.MonoSmall,
                color = ObsidianColors.OnSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(ObsidianColors.SurfaceContainerHighest)
                .border(1.dp, ObsidianColors.OutlineVariant, CircleShape)
                .clickable(onClick = onDelete),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = deleteContentDescription,
                tint = ObsidianColors.OnSurfaceVariant,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
private fun EmptyLibraryState(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(ObsidianColors.SurfaceContainerLow)
            .border(1.dp, ObsidianColors.OutlineVariant, RoundedCornerShape(16.dp))
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = ObsidianColors.OnSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
