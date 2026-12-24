package com.nineeightsixfour.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nineeightsixfour.app.sniffer.DetectedMedia
import com.nineeightsixfour.app.ui.theme.ObsidianColors
import com.nineeightsixfour.app.ui.theme.ObsidianTextStyles
import com.nineeightsixfour.app.ui.theme.radialHalo

@Composable
fun DetectedVideosSheetContent(
    detectedList: List<DetectedMedia>,
    onClear: () -> Unit,
    onSelectMedia: (DetectedMedia) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header: Detected Videos (N) + Clear pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Detected Videos (${detectedList.size})",
                style = MaterialTheme.typography.titleLarge,
                color = ObsidianColors.OnSurface
            )

            Surface(
                onClick = onClear,
                shape = CircleShape,
                color = ObsidianColors.SurfaceContainerHigh,
                border = BorderStroke(1.dp, ObsidianColors.OutlineVariant)
            ) {
                Text(
                    text = "Clear",
                    style = MaterialTheme.typography.labelSmall,
                    color = ObsidianColors.OnSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // Scrollable list of detected media cards
        LazyColumn(
            modifier = Modifier.heightIn(max = 400.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(detectedList, key = { _, item -> item.url }) { index, media ->
                DetectedMediaCard(
                    media = media,
                    isFeatured = index == 0,
                    onClick = { onSelectMedia(media) }
                )
            }
        }
    }
}

@Composable
private fun DetectedMediaCard(
    media: DetectedMedia,
    isFeatured: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ObsidianColors.SurfaceContainerHigh)
            .border(1.dp, ObsidianColors.OutlineVariant, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(ObsidianColors.SurfaceContainerHighest)
                        .border(1.dp, ObsidianColors.OutlineVariant, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = media.type.label,
                        style = ObsidianTextStyles.MonoSmall,
                        color = ObsidianColors.OnSurface
                    )
                }

                media.qualityLabel?.takeIf { it.isNotBlank() }?.let { quality ->
                    Text(
                        text = quality,
                        style = ObsidianTextStyles.MonoSmall,
                        color = ObsidianColors.OnSurfaceVariant
                    )
                }
            }

            Text(
                text = media.title,
                style = MaterialTheme.typography.titleMedium,
                color = ObsidianColors.OnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = media.url.removePrefix("https://").removePrefix("http://"),
                style = ObsidianTextStyles.MonoSmall,
                color = ObsidianColors.OnSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Circular clip trigger: luminous white primary on newest detected video, elevated dark on others
        val buttonBg = if (isFeatured) ObsidianColors.Primary else ObsidianColors.SurfaceContainerHighest
        val buttonFg = if (isFeatured) ObsidianColors.OnPrimary else ObsidianColors.OnSurface
        val buttonModifier = Modifier
            .size(40.dp)
            .let { mod -> if (isFeatured) mod.radialHalo(alpha = 0.22f, radiusScale = 1.55f) else mod }
            .clip(CircleShape)
            .background(buttonBg)
            .let { mod ->
                if (!isFeatured) mod.border(1.dp, ObsidianColors.OutlineVariant, CircleShape) else mod
            }
            .clickable(onClick = onClick)

        Box(
            modifier = buttonModifier,
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.ContentCut,
                contentDescription = "Clip ${media.title}",
                tint = buttonFg,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
