package com.luma.camera.feature.gallery

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.luma.camera.core.graphics.UltraHdrSupport
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaCharcoal
import com.luma.camera.ui.theme.LumaErrorAccent
import com.luma.camera.ui.theme.LumaFavoritePink
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MediaViewerScreen(
    items: List<MediaItem>,
    initialMediaId: Long,
    onBack: () -> Unit,
    onEditPhoto: (Long) -> Unit,
    onEditVideo: (Long) -> Unit = {},
    onToggleFavorite: (MediaItem) -> Unit,
    onDeleteMedia: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    if (items.isEmpty()) {
        onBack()
        return
    }

    val initialIndex = items.indexOfFirst { it.id == initialMediaId }.coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { items.size })
    val currentItem = items.getOrNull(pagerState.currentPage) ?: items.first()

    var showDeleteDialog by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var currentIsUltraHdr by remember { mutableStateOf(false) }

    LaunchedEffect(currentItem.uriString, currentItem.type) {
        currentIsUltraHdr = if (currentItem.type == MediaType.PHOTO && UltraHdrSupport.isPlatformSupported) {
            withContext(Dispatchers.IO) {
                UltraHdrSupport.detectGainmapInUri(context.contentResolver, Uri.parse(currentItem.uriString))
            }
        } else {
            false
        }
    }

    DisposableEffect(currentIsUltraHdr) {
        UltraHdrSupport.setWindowHdrMode(context, currentIsUltraHdr)
        onDispose {
            UltraHdrSupport.setWindowHdrMode(context, false)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LumaBlack),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(item.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = newScale
                            offset = if (newScale > 1f) offset + pan else Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = Uri.parse(item.uriString),
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                )

                if (item.type == MediaType.VIDEO) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(LumaBlack.copy(alpha = 0.7f))
                            .border(1.dp, LumaWhite.copy(alpha = 0.5f), CircleShape)
                            .clickable { openMediaInSystemViewer(context, item) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play video",
                            tint = LumaWhite,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }
            }
        }

        // Top viewer bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerIconButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                onClick = onBack,
            )
            if (currentIsUltraHdr) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(LumaAccentSoft)
                        .border(1.dp, LumaAccent.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "ULTRA HDR",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaAccent,
                    )
                }
            }
            ViewerIconButton(
                icon = Icons.Rounded.Info,
                contentDescription = "Media info",
                onClick = { showInfoSheet = !showInfoSheet },
            )
        }

        // Optional metadata card
        if (showInfoSheet) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 86.dp, start = 20.dp, end = 20.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(LumaCharcoal.copy(alpha = 0.94f))
                    .border(1.dp, LumaOutline, RoundedCornerShape(16.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = currentItem.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = LumaWhite,
                )
                val dateText = remember(currentItem.createdAtMs) {
                    SimpleDateFormat("MMM dd, yyyy  HH:mm", Locale.US).format(Date(currentItem.createdAtMs))
                }
                Text(text = dateText, style = MaterialTheme.typography.bodyMedium, color = LumaGreyPrimary)
                val sizeMb = String.format(Locale.US, "%.2f MB", currentItem.sizeBytes / (1024f * 1024f))
                Text(
                    text = "${currentItem.width}×${currentItem.height}  •  $sizeMb  •  ${currentItem.lensFacing.name}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreyPrimary,
                )
                currentItem.appliedFilterPresetId?.let { filterId ->
                    Text(
                        text = "Filter: $filterId",
                        style = MaterialTheme.typography.labelMedium,
                        color = LumaAccent,
                    )
                }
            }
        }

        // Bottom actions bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(LumaBlack.copy(alpha = 0.78f))
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerActionItem(
                icon = if (currentItem.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                label = "Favorite",
                tint = if (currentItem.isFavorite) LumaFavoritePink else LumaWhite,
                onClick = { onToggleFavorite(currentItem) },
            )
            ViewerActionItem(
                icon = Icons.Rounded.AutoFixHigh,
                label = "Edit",
                tint = LumaAccent,
                onClick = {
                    if (currentItem.type == MediaType.VIDEO) {
                        onEditVideo(currentItem.id)
                    } else {
                        onEditPhoto(currentItem.id)
                    }
                },
            )
            ViewerActionItem(
                icon = Icons.Rounded.Share,
                label = "Share",
                tint = LumaWhite,
                onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = currentItem.mimeType
                        putExtra(Intent.EXTRA_STREAM, Uri.parse(currentItem.uriString))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, "Share via"))
                    }
                },
            )
            ViewerActionItem(
                icon = Icons.Rounded.DeleteOutline,
                label = "Delete",
                tint = LumaErrorAccent,
                onClick = { showDeleteDialog = true },
            )
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = LumaCharcoal,
            title = { Text("Delete media?", color = LumaWhite) },
            text = {
                Text(
                    "This removes the file from your device and LUMA gallery.",
                    color = LumaGreyPrimary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDeleteMedia(currentItem)
                        if (items.size <= 1) onBack()
                    },
                ) {
                    Text("DELETE", color = LumaErrorAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("CANCEL", color = LumaWhite)
                }
            },
        )
    }
}

@Composable
private fun ViewerIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(LumaSurface.copy(alpha = 0.85f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = LumaWhite,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ViewerActionItem(
    icon: ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = LumaGreyPrimary,
        )
    }
}
