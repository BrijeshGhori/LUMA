package com.luma.camera.feature.video

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.camera.core.graphics.FilterThumbnailGenerator
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.DateStampAnchor
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampFont
import com.luma.camera.domain.model.DateStampFormat
import com.luma.camera.domain.model.DateStampSourceMode
import com.luma.camera.domain.model.TimerStampConfig
import com.luma.camera.domain.model.TimerStampFormat
import com.luma.camera.domain.model.TimerTimelineMode
import com.luma.camera.domain.model.TimerUpdateInterval
import com.luma.camera.domain.model.VideoEditingState
import com.luma.camera.domain.model.VideoExportQuality
import com.luma.camera.domain.model.VideoOutputSpec
import com.luma.camera.feature.editor.ColorGradingPanel
import com.luma.camera.feature.editor.CurveEditorPanel
import com.luma.camera.feature.editor.HslMixerPanel
import com.luma.camera.ui.components.FilterStrip
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaCharcoal
import com.luma.camera.ui.theme.LumaErrorAccent
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

private val OverlayColors = listOf(
    0xFFFFA858L,
    0xFFFF4D3AL,
    0xFFFFE066L,
    0xFFF5F3EEL,
    0xFF66FF88L,
    0xFFFFFFFFL,
    0xFFC7CCD1L,
    0xFF000000L,
)

@Composable
fun VideoEditorScreen(
    viewModel: VideoEditorViewModel,
    thumbnailGenerator: FilterThumbnailGenerator,
    backHandlerEnabled: Boolean,
    onNavigateBack: () -> Unit,
    onOpenMedia: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BackHandler(enabled = backHandlerEnabled) {
        if (uiState.showDiscardDialog) {
            viewModel.dismissDiscardDialog()
        } else {
            viewModel.requestBack(onNavigateBack)
        }
    }

    LaunchedEffect(uiState.thumbnailSourceBitmap) {
        uiState.thumbnailSourceBitmap?.let { thumbnailGenerator.clearIfSourceChanged(it.generationId) }
    }

    LaunchedEffect(uiState.savedNotice) {
        if (uiState.savedNotice != null) {
            delay(4000L)
            viewModel.dismissNotice()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LumaBlack),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VideoIconButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                enabled = !uiState.isExporting,
                onClick = { viewModel.requestBack(onNavigateBack) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VideoIconButton(
                    icon = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "Undo",
                    enabled = uiState.canUndo && !uiState.isExporting,
                    onClick = viewModel::undo,
                )
                VideoIconButton(
                    icon = Icons.AutoMirrored.Rounded.Redo,
                    contentDescription = "Redo",
                    enabled = uiState.canRedo && !uiState.isExporting,
                    onClick = viewModel::redo,
                )
                VideoIconButton(
                    icon = Icons.Rounded.RestartAlt,
                    contentDescription = "Reset",
                    enabled = uiState.hasUnsavedChanges && !uiState.isExporting,
                    onClick = viewModel::resetAll,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (uiState.isExporting) LumaSurface else LumaAccent)
                    .clickable(enabled = !uiState.isExporting && uiState.mediaItem != null) {
                        viewModel.exportVideo()
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (uiState.isExporting) "…" else "EXPORT",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (uiState.isExporting) LumaGreyPrimary else LumaBlack,
                )
            }
        }

        // Video preview with live GL filter, LUT, adjustments, aspect crop & composited stamps
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            val item = uiState.mediaItem
            when {
                uiState.isLoading -> CircularProgressIndicator(color = LumaAccent)
                item != null -> {
                    val outSpec = remember(
                        uiState.displayWidth,
                        uiState.displayHeight,
                        uiState.editingState.outputAspectRatio,
                        uiState.editingState.exportQuality,
                    ) {
                        VideoOutputSpec.resolve(
                            displayWidth = uiState.displayWidth,
                            displayHeight = uiState.displayHeight,
                            targetAspectRatio = uiState.editingState.outputAspectRatio,
                            exportQuality = uiState.editingState.exportQuality,
                        )
                    }
                    val previewAspect = (outSpec.width.toFloat() / outSpec.height.coerceAtLeast(1).toFloat())
                        .coerceIn(0.4f, 2.5f)
                    val dragEnabled = uiState.selectedTab == VideoStudioTab.STAMP &&
                        uiState.editingState.hasOverlayEffect() &&
                        !uiState.isExporting

                    Box(
                        modifier = Modifier
                            .aspectRatio(previewAspect)
                            .clip(RoundedCornerShape(14.dp))
                            .pointerInput(dragEnabled) {
                                if (!dragEnabled) return@pointerInput
                                detectDragGestures(
                                    onDragEnd = viewModel::commitGesture,
                                    onDragCancel = viewModel::commitGesture,
                                ) { change, drag ->
                                    change.consume()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    viewModel.dragActiveStampBy(drag.x / w, drag.y / h)
                                }
                            }
                            .clickable(enabled = !dragEnabled) { viewModel.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        VideoFilteredPreviewView(
                            uri = Uri.parse(item.uriString),
                            displayWidth = uiState.displayWidth,
                            displayHeight = uiState.displayHeight,
                            editingState = uiState.editingState,
                            activePreset = viewModel.findPresetById(uiState.editingState.filterState.presetId),
                            recordingTimestampMs = item.createdAtMs,
                            cameraLabel = uiState.cameraLabel,
                            gpsText = uiState.gpsText,
                            isPlaying = uiState.isPlaying,
                            seekRequest = uiState.seekRequest,
                            lutLoader = viewModel.lutLoader,
                            onPositionChanged = viewModel::onPlaybackPositionChanged,
                            onPrepared = viewModel::onPlayerPrepared,
                            onPlaybackEnded = viewModel::onPlaybackEnded,
                            modifier = Modifier.fillMaxSize(),
                        )

                        if (!uiState.isPlaying && !uiState.isExporting) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(LumaBlack.copy(alpha = 0.55f))
                                    .clickable { viewModel.togglePlayPause() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Play",
                                    tint = LumaWhite,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                        }
                    }
                }
                else -> Text(
                    text = uiState.errorMessage ?: "Unable to load video.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LumaGreyPrimary,
                )
            }

            // Saved notice pill
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.savedNotice != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
            ) {
                val completed = uiState.exportStatus as? VideoExportStatus.Completed
                uiState.savedNotice?.let { notice ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(LumaBlack.copy(alpha = 0.88f))
                            .border(1.dp, LumaAccent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(notice, style = MaterialTheme.typography.labelMedium, color = LumaAccent)
                        if (completed != null) {
                            Text(
                                text = "VIEW",
                                style = MaterialTheme.typography.labelSmall,
                                color = LumaWhite,
                                modifier = Modifier.clickable { onOpenMedia(completed.mediaId) },
                            )
                        }
                    }
                }
            }

            // Error notice
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.errorMessage != null && uiState.mediaItem != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 16.dp, end = 16.dp),
            ) {
                uiState.errorMessage?.let { err ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(LumaBlack.copy(alpha = 0.9f))
                            .border(1.dp, LumaErrorAccent.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(err, style = MaterialTheme.typography.labelMedium, color = LumaErrorAccent, modifier = Modifier.weight(1f, fill = false))
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = LumaGreyPrimary, modifier = Modifier.size(16.dp).clickable(onClick = viewModel::dismissNotice))
                    }
                }
            }

            // Export progress overlay
            val processing = uiState.exportStatus as? VideoExportStatus.Processing
            androidx.compose.animation.AnimatedVisibility(
                visible = processing != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                val pct = ((processing?.progress ?: 0f) * 100f).toInt().coerceIn(0, 100)
                Box(
                    modifier = Modifier.fillMaxSize().background(LumaBlack.copy(alpha = 0.66f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .width(240.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(LumaCharcoal)
                            .border(1.dp, LumaOutline, RoundedCornerShape(18.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Exporting Video · $pct%", style = MaterialTheme.typography.titleSmall, color = LumaWhite)
                        LinearProgressIndicator(
                            progress = { processing?.progress ?: 0f },
                            color = LumaAccent,
                            trackColor = LumaWhite.copy(alpha = 0.16f),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "CANCEL",
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaGreyPrimary,
                            modifier = Modifier.clickable(onClick = viewModel::cancelExport).padding(4.dp),
                        )
                    }
                }
            }
        }

        // Transport bar (Play/Pause + seek bar + timecode)
        val totalMs = uiState.editingState.sourceDurationMs.coerceAtLeast(1L)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(LumaCharcoal)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VideoIconButton(
                icon = if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (uiState.isPlaying) "Pause" else "Play",
                enabled = !uiState.isExporting,
                onClick = viewModel::togglePlayPause,
            )
            Text(
                text = formatMs(uiState.currentPositionMs),
                style = MaterialTheme.typography.labelSmall,
                color = LumaWhite,
            )
            Slider(
                value = uiState.currentPositionMs.toFloat().coerceIn(0f, totalMs.toFloat()),
                onValueChange = { viewModel.requestSeek(it.toLong()) },
                valueRange = 0f..totalMs.toFloat(),
                enabled = !uiState.isExporting,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = LumaWhite,
                    activeTrackColor = LumaAccent,
                    inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                ),
            )
            Text(
                text = formatMs(totalMs),
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreyPrimary,
            )
        }

        // Tool panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(LumaCharcoal)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.FILTERS) {
                FilterStrip(
                    presets = uiState.availableFilters,
                    selectedPresetId = uiState.editingState.filterState.presetId,
                    intensity = uiState.editingState.filterState.intensity,
                    favoriteIds = uiState.favoriteFilterIds,
                    recentIds = uiState.recentFilterIds,
                    thumbnailSource = uiState.thumbnailSourceBitmap,
                    thumbnailGenerator = thumbnailGenerator,
                    onPresetSelected = viewModel::selectFilter,
                    onIntensityChanged = viewModel::setFilterIntensity,
                    onToggleFavorite = viewModel::toggleFavoriteFilter,
                    onImportLut = viewModel::importCustomLut,
                    onDeleteCustomLut = { viewModel.deleteCustomLut(it.id) },
                    userLookTagsById = uiState.userLookTagsById,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.ADJUST) {
                val adj = uiState.selectedAdjustment
                val valNow = viewModel.getAdjustmentValue(adj, uiState.editingState)
                val isZero = abs(valNow - adj.defaultValue) <= 1e-4f
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(adj.label.uppercase(), style = MaterialTheme.typography.labelMedium, color = LumaGreyPrimary)
                        Text(
                            text = String.format(Locale.US, "%+.2f", if (isZero) 0f else valNow),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isZero) LumaWhite else LumaAccent,
                            modifier = Modifier.clickable {
                                viewModel.setAdjustmentValue(adj, adj.defaultValue)
                                viewModel.commitGesture()
                            },
                        )
                    }
                    Slider(
                        value = valNow,
                        onValueChange = { viewModel.setAdjustmentValue(adj, it) },
                        onValueChangeFinished = viewModel::commitGesture,
                        valueRange = adj.min..adj.max,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = LumaWhite,
                            activeTrackColor = LumaAccent,
                            inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                        ),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(VideoAdjustment.entries) { entry ->
                            val selected = entry == adj
                            val modified = abs(viewModel.getAdjustmentValue(entry, uiState.editingState) - entry.defaultValue) > 1e-4f
                            StudioChip(
                                label = entry.label,
                                selected = selected,
                                modified = modified,
                                onClick = { viewModel.selectAdjustment(entry) },
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.CURVES) {
                CurveEditorPanel(
                    curves = uiState.editingState.filterState.curves,
                    enabled = !uiState.isExporting,
                    onCurvesChanged = viewModel::setCurves,
                    onGestureFinished = viewModel::commitGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.HSL) {
                HslMixerPanel(
                    mixer = uiState.editingState.filterState.hslMixer,
                    enabled = !uiState.isExporting,
                    onMixerChanged = viewModel::setHslMixer,
                    onGestureFinished = viewModel::commitGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.GRADE) {
                ColorGradingPanel(
                    grading = uiState.editingState.filterState.colorGrading,
                    enabled = !uiState.isExporting,
                    onGradingChanged = viewModel::setColorGrading,
                    onGestureFinished = viewModel::commitGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.TRIM) {
                Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    VideoTrimTimeline(
                        thumbnails = uiState.thumbnails,
                        durationMs = uiState.editingState.sourceDurationMs,
                        trimStartMs = uiState.editingState.trimStartMs,
                        trimEndMs = uiState.editingState.effectiveTrimEndMs,
                        currentPositionMs = uiState.currentPositionMs,
                        enabled = !uiState.isExporting,
                        onTrimChanged = { s, e -> viewModel.setTrimRange(s, e) },
                        onTrimFinished = viewModel::commitGesture,
                        onSeek = viewModel::requestSeek,
                    )
                }
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.AUDIO) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!uiState.sourceHasAudio) {
                        Text(
                            text = "This video has no audio track.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LumaGreyPrimary,
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (uiState.editingState.isMuted) LumaErrorAccent.copy(alpha = 0.2f) else LumaAccentSoft)
                                    .border(
                                        1.dp,
                                        if (uiState.editingState.isMuted) LumaErrorAccent else LumaAccent,
                                        RoundedCornerShape(14.dp),
                                    )
                                    .clickable(onClick = viewModel::toggleMute)
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = if (uiState.editingState.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = null,
                                    tint = if (uiState.editingState.isMuted) LumaErrorAccent else LumaAccent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = if (uiState.editingState.isMuted) "MUTED" else "AUDIO ON",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (uiState.editingState.isMuted) LumaErrorAccent else LumaAccent,
                                )
                            }
                            Text(
                                text = "${(uiState.editingState.volume * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = LumaWhite,
                            )
                        }
                        Slider(
                            value = uiState.editingState.volume,
                            onValueChange = viewModel::setVolume,
                            onValueChangeFinished = viewModel::commitGesture,
                            valueRange = 0f..1.5f,
                            colors = SliderDefaults.colors(
                                thumbColor = LumaWhite,
                                activeTrackColor = LumaAccent,
                                inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                            ),
                        )
                    }
                }
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.STAMP) {
                VideoStampPanel(
                    state = uiState.editingState,
                    onToggleDate = viewModel::toggleDateStamp,
                    onUpdateDate = viewModel::updateDateStampConfig,
                    onToggleTimer = viewModel::toggleTimerStamp,
                    onUpdateTimer = viewModel::updateTimerStampConfig,
                    onCommit = viewModel::commitGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == VideoStudioTab.EXPORT) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val streamCopy = uiState.editingState.canStreamCopy(uiState.sourceHasAudio)
                    Text(
                        text = if (streamCopy) "LOSSLESS STREAM COPY READY (fast trim/mute)" else "HARDWARE GL TRANSCODE (filters / overlays / crop / gain)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (streamCopy) LumaAccent else LumaGreyPrimary,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            StudioChip(
                                label = "Original AR",
                                selected = uiState.editingState.outputAspectRatio == null,
                                onClick = { viewModel.selectOutputAspectRatio(null) },
                            )
                        }
                        items(AspectRatioOption.entries) { ar ->
                            StudioChip(
                                label = ar.label,
                                selected = uiState.editingState.outputAspectRatio == ar,
                                onClick = { viewModel.selectOutputAspectRatio(ar) },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VideoExportQuality.entries.forEach { q ->
                            StudioChip(
                                label = q.label,
                                selected = uiState.editingState.exportQuality == q,
                                onClick = { viewModel.selectExportQuality(q) },
                            )
                        }
                    }
                }
            }

            // Bottom scrollable studio tab bar supporting all Pro Color + Video tabs cleanly
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(VideoStudioTab.entries) { tab ->
                    val selected = tab == uiState.selectedTab
                    Text(
                        text = tab.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) LumaAccent else LumaGreySecondary,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) LumaAccentSoft else LumaCharcoal)
                            .clickable { viewModel.selectTab(tab) }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }

    if (uiState.showDiscardDialog) {
        Dialog(onDismissRequest = viewModel::dismissDiscardDialog) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(LumaCharcoal)
                    .border(1.dp, LumaOutline, RoundedCornerShape(22.dp))
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Discard video edits?", style = MaterialTheme.typography.titleMedium, color = LumaWhite)
                Text("Your unsaved trim, filter, and overlay changes will be lost.", style = MaterialTheme.typography.bodyMedium, color = LumaGreyPrimary)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, LumaErrorAccent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                            .clickable {
                                viewModel.confirmDiscard()
                                onNavigateBack()
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) {
                        Text("Discard", style = MaterialTheme.typography.labelLarge, color = LumaErrorAccent)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(LumaWhite)
                            .clickable(onClick = viewModel::dismissDiscardDialog)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) {
                        Text("Keep Editing", style = MaterialTheme.typography.labelLarge, color = LumaBlack)
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoStampPanel(
    state: VideoEditingState,
    onToggleDate: () -> Unit,
    onUpdateDate: (Boolean, (DateStampConfig) -> DateStampConfig) -> Unit,
    onToggleTimer: () -> Unit,
    onUpdateTimer: (Boolean, (TimerStampConfig) -> TimerStampConfig) -> Unit,
    onCommit: () -> Unit,
) {
    var mode by remember { mutableIntStateOf(0) } // 0 = Date Stamp, 1 = Recording Timer
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 185.dp)
            .padding(horizontal = 14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioChip(
                label = if (state.filterState.dateStampEnabled) "Date: ON" else "Date Stamp",
                selected = mode == 0,
                onClick = { mode = 0 },
            )
            StudioChip(
                label = if (state.timerStampEnabled) "Timer: ON" else "Rec Timer",
                selected = mode == 1,
                onClick = { mode = 1 },
            )
            StudioChip(
                label = if (mode == 0) {
                    if (state.filterState.dateStampEnabled) "Turn Off" else "Enable"
                } else {
                    if (state.timerStampEnabled) "Turn Off" else "Enable"
                },
                selected = if (mode == 0) state.filterState.dateStampEnabled else state.timerStampEnabled,
                onClick = { if (mode == 0) onToggleDate() else onToggleTimer() },
            )
        }

        if (mode == 0) {
            val c = state.filterState.dateStampConfig
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(DateStampFormat.entries) { fmt ->
                    StudioChip(
                        label = fmt.label,
                        selected = c.format == fmt,
                        onClick = { onUpdateDate(true) { it.copy(format = fmt, sourceMode = DateStampSourceMode.CAPTURE_DATE) } },
                    )
                }
            }
            OutlinedTextField(
                value = c.customText,
                onValueChange = { text ->
                    onUpdateDate(false) {
                        it.copy(
                            customText = text.take(36),
                            sourceMode = if (text.isBlank()) DateStampSourceMode.CAPTURE_DATE else DateStampSourceMode.CUSTOM_TEXT,
                        )
                    }
                },
                singleLine = true,
                placeholder = { Text("Optional custom text", style = MaterialTheme.typography.bodySmall, color = LumaGreySecondary) },
                textStyle = MaterialTheme.typography.bodySmall.copy(color = LumaWhite),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LumaAccent,
                    unfocusedBorderColor = LumaOutline,
                    focusedContainerColor = LumaSurface,
                    unfocusedContainerColor = LumaSurface,
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(OverlayColors) { argb ->
                    ColorDot(argb, c.textColorArgb == argb) { onUpdateDate(true) { it.copy(textColorArgb = argb) } }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                items(DateStampAnchor.entries) { anchor ->
                    StudioChip(anchor.label, c.anchor == anchor) {
                        onUpdateDate(true) { it.copy(anchor = anchor, offsetXFraction = 0f, offsetYFraction = 0f) }
                    }
                }
            }
        } else {
            val t = state.timerStampConfig
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TimerStampConfig.presets) { (name, presetCfg) ->
                    StudioChip(
                        label = name,
                        selected = t.presetId == presetCfg.presetId,
                        onClick = { onUpdateTimer(true) { presetCfg } },
                    )
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TimerStampFormat.entries) { fmt ->
                    StudioChip(fmt.label, t.format == fmt) { onUpdateTimer(true) { it.copy(format = fmt) } }
                }
                items(TimerTimelineMode.entries) { tl ->
                    StudioChip(tl.label, t.timelineMode == tl) { onUpdateTimer(true) { it.copy(timelineMode = tl) } }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TimerUpdateInterval.entries) { iv ->
                    StudioChip(iv.label, t.updateInterval == iv) { onUpdateTimer(true) { it.copy(updateInterval = iv) } }
                }
                items(DateStampFont.entries) { f ->
                    StudioChip(f.label, t.font == f) { onUpdateTimer(true) { it.copy(font = f) } }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(OverlayColors) { argb ->
                    ColorDot(argb, t.textColorArgb == argb) { onUpdateTimer(true) { it.copy(textColorArgb = argb) } }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                items(DateStampAnchor.entries) { anchor ->
                    StudioChip(anchor.label, t.anchor == anchor) {
                        onUpdateTimer(true) { it.copy(anchor = anchor, offsetXFraction = 0f, offsetYFraction = 0f) }
                    }
                }
            }
            Slider(
                value = t.fontSizeFraction,
                onValueChange = { v -> onUpdateTimer(false) { it.copy(fontSizeFraction = v) } },
                onValueChangeFinished = onCommit,
                valueRange = 0.014f..0.06f,
                colors = SliderDefaults.colors(
                    thumbColor = LumaWhite,
                    activeTrackColor = LumaAccent,
                    inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                ),
            )
        }
    }
}

@Composable
private fun ColorDot(argb: Long, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(if (selected) 24.dp else 20.dp)
            .clip(CircleShape)
            .background(Color(argb.toInt()))
            .border(if (selected) 2.dp else 1.dp, if (selected) LumaAccent else LumaWhite.copy(alpha = 0.4f), CircleShape)
            .clickable(onClick = onClick),
    )
}

@Composable
private fun StudioChip(label: String, selected: Boolean, modified: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) LumaAccentSoft else LumaSurface)
            .border(
                width = 1.dp,
                color = when {
                    selected -> LumaAccent
                    modified -> LumaAccent.copy(alpha = 0.45f)
                    else -> LumaOutline
                },
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) LumaAccent else LumaWhite, maxLines = 1)
    }
}

@Composable
private fun VideoIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(LumaSurface)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) LumaWhite else LumaGreySecondary.copy(alpha = 0.35f),
            modifier = Modifier.size(18.dp),
        )
    }
}
