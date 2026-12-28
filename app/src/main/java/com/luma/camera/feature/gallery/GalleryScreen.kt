package com.luma.camera.feature.gallery

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.luma.camera.core.storage.LumaBackupManager
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaCharcoal
import com.luma.camera.ui.theme.LumaFavoritePink
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun GalleryScreen(
    viewModel: GalleryViewModel,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    backupManager: LumaBackupManager? = null,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showBackupDialog by remember { mutableStateOf(false) }
    var backupStatus by remember { mutableStateOf<String?>(null) }

    val importPhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.importPhoto(
                uri = uri,
                onImported = { item ->
                    backupStatus = "Imported ${item.displayName}"
                    onOpenMedia(item)
                },
                onError = { msg -> backupStatus = msg },
            )
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null && backupManager != null) {
            scope.launch {
                backupManager.exportToUri(uri).fold(
                    onSuccess = { s ->
                        backupStatus = "Exported ${s.userLooksCount} looks & ${s.editProjectsCount} projects"
                    },
                    onFailure = { e -> backupStatus = e.message ?: "Backup export failed" },
                )
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && backupManager != null) {
            scope.launch {
                backupManager.importFromUri(uri).fold(
                    onSuccess = { s ->
                        backupStatus = "Imported ${s.userLooksCount} looks & ${s.editProjectsCount} projects"
                    },
                    onFailure = { e -> backupStatus = e.message ?: "Backup import failed" },
                )
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LumaBlack),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(LumaSurface)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to camera",
                    tint = LumaWhite,
                    modifier = Modifier.size(19.dp),
                )
            }

            Text(
                text = "GALLERY",
                style = MaterialTheme.typography.labelLarge,
                color = LumaWhite,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${uiState.items.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreyPrimary,
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(LumaSurface)
                        .clickable {
                            importPhotoLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddPhotoAlternate,
                        contentDescription = "Import photo",
                        tint = LumaAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (backupManager != null) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(LumaSurface)
                            .clickable { showBackupDialog = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Backup,
                            contentDescription = "Backup and restore",
                            tint = LumaWhite,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }

        backupStatus?.let { msg ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(LumaSurface)
                    .border(1.dp, LumaAccent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = msg, style = MaterialTheme.typography.labelSmall, color = LumaAccent)
                Text(
                    text = "OK",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaWhite,
                    modifier = Modifier.clickable { backupStatus = null },
                )
            }
        }

        if (showBackupDialog && backupManager != null) {
            AlertDialog(
                onDismissRequest = { showBackupDialog = false },
                containerColor = LumaCharcoal,
                title = { Text("Backup & Restore", color = LumaWhite) },
                text = {
                    Text(
                        "Export or restore your saved Film Lab looks and non-destructive edit projects as JSON.",
                        color = LumaGreyPrimary,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showBackupDialog = false
                            exportBackupLauncher.launch("luma_backup_${System.currentTimeMillis()}.json")
                        },
                    ) {
                        Text("EXPORT JSON", color = LumaAccent)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showBackupDialog = false
                            importBackupLauncher.launch(arrayOf("application/json", "*/*"))
                        },
                    ) {
                        Text("IMPORT JSON", color = LumaWhite)
                    }
                },
            )
        }

        // Filter chips
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(GalleryFilter.entries) { filter ->
                val isSelected = filter == uiState.selectedFilter
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isSelected) LumaAccentSoft else LumaSurface)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) LumaAccent else LumaOutline,
                            shape = RoundedCornerShape(16.dp),
                        )
                        .clickable { viewModel.selectFilter(filter) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) LumaAccent else LumaWhite,
                    )
                }
            }
        }

        // Grid or empty state
        if (uiState.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(LumaSurface)
                            .border(1.dp, LumaOutline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            tint = LumaGreyPrimary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Text(
                        text = when (uiState.selectedFilter) {
                            GalleryFilter.FAVORITES -> "No favorites yet"
                            GalleryFilter.EDITED -> "No edited photos yet"
                            GalleryFilter.VIDEOS -> "No videos captured yet"
                            else -> "Your shots will appear here"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = LumaGreySecondary,
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                items(uiState.items, key = { it.id }) { item ->
                    GalleryGridCell(
                        item = item,
                        onClick = { onOpenMedia(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryGridCell(
    item: MediaItem,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(8.dp))
            .background(LumaSurface)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = Uri.parse(item.uriString),
            contentDescription = item.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        if (item.isFavorite) {
            Icon(
                imageVector = Icons.Rounded.Favorite,
                contentDescription = "Favorite",
                tint = LumaFavoritePink,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(14.dp),
            )
        }

        if (item.lastEditedAtMs != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(LumaBlack.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoFixHigh,
                    contentDescription = "Edited",
                    tint = LumaAccent,
                    modifier = Modifier.size(11.dp),
                )
            }
        }

        if (item.type == MediaType.VIDEO) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(LumaBlack.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Video",
                    tint = LumaWhite,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = formatVideoDuration(item.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaWhite,
                )
            }
        }
    }
}

private fun formatVideoDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}
