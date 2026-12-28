package com.luma.camera.feature.editor

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.camera.core.graphics.FilterThumbnailGenerator
import com.luma.camera.core.graphics.UltraHdrSupport
import com.luma.camera.core.permissions.LocationCoordinatesProvider
import com.luma.camera.domain.model.EditingState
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

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    thumbnailGenerator: FilterThumbnailGenerator,
    backHandlerEnabled: Boolean,
    onNavigateOut: (PendingEditorNavigation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // On Android 10+, ACCESS_MEDIA_LOCATION is required to read unredacted GPS EXIF from photos.
    val mediaLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        // Always attempt reload & toggle so owned LUMA photos still read GPS even if declined.
        viewModel.togglePhotoExifGps(true)
    }

    // Single authoritative back handler while the editor destination is active.
    BackHandler(enabled = backHandlerEnabled) {
        when {
            uiState.showDiscardDialog -> viewModel.dismissDiscardDialog()
            uiState.showExportSheet -> viewModel.setShowExportSheet(false)
            uiState.showHistorySheet -> viewModel.setShowHistorySheet(false)
            uiState.showSaveLookDialog -> viewModel.setShowSaveLookDialog(false)
            else -> viewModel.requestNavigation(PendingEditorNavigation.Back, onNavigateOut)
        }
    }

    LaunchedEffect(uiState.sourceBitmap) {
        uiState.sourceBitmap?.let { bmp ->
            thumbnailGenerator.clearIfSourceChanged(bmp.generationId)
        }
    }

    LaunchedEffect(uiState.savedNotice) {
        if (uiState.savedNotice != null) {
            delay(4000L)
            viewModel.dismissNotice()
        }
    }

    DisposableEffect(uiState.sourceHasUltraHdr) {
        UltraHdrSupport.setWindowHdrMode(context, uiState.sourceHasUltraHdr)
        onDispose {
            UltraHdrSupport.setWindowHdrMode(context, false)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LumaBlack),
    ) {
        // Top editor bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorIconButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                enabled = !uiState.isExporting,
                onClick = {
                    viewModel.requestNavigation(PendingEditorNavigation.Back, onNavigateOut)
                },
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorIconButton(
                    icon = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "Undo",
                    enabled = uiState.canUndo && !uiState.isExporting,
                    onClick = viewModel::undo,
                )
                EditorIconButton(
                    icon = Icons.AutoMirrored.Rounded.Redo,
                    contentDescription = "Redo",
                    enabled = uiState.canRedo && !uiState.isExporting,
                    onClick = viewModel::redo,
                )
                EditorIconButton(
                    icon = Icons.Rounded.History,
                    contentDescription = "Edit history",
                    enabled = uiState.historyEntries.isNotEmpty() && !uiState.isExporting,
                    onClick = { viewModel.setShowHistorySheet(true) },
                )
                EditorIconButton(
                    icon = Icons.Rounded.RestartAlt,
                    contentDescription = "Reset adjustments",
                    enabled = uiState.sourceBitmap != null && !uiState.isExporting,
                    onClick = viewModel::resetAll,
                )
                if (uiState.sourceHasUltraHdr) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(8.dp))
                            .background(LumaAccentSoft)
                            .border(1.dp, LumaAccent.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "HDR",
                            style = MaterialTheme.typography.labelSmall,
                            color = LumaAccent,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        when {
                            uiState.isExporting -> LumaSurface
                            uiState.hasUnsavedChanges -> LumaAccent
                            else -> LumaWhite
                        },
                    )
                    .clickable(enabled = !uiState.isExporting && uiState.sourceBitmap != null) {
                        viewModel.setShowExportSheet(true)
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (uiState.isExporting) {
                    CircularProgressIndicator(
                        color = LumaAccent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Text(
                        text = "SAVE",
                        style = MaterialTheme.typography.labelLarge,
                        color = LumaBlack,
                    )
                }
            }
        }

        if (uiState.hasRecoverableDraft) {
            DraftRecoveryBanner(
                draftTimestampMs = uiState.recoverableDraftTimestampMs,
                onResume = viewModel::resumeRecoverableDraft,
                onDiscard = viewModel::discardRecoverableDraft,
            )
        }

        // Large image preview with strictly isolated gestures per tab:
        // - CROP tab: 1-finger drags crop handles, 2-finger pinch zooms/pans (NO Before/After conflict).
        // - RETOUCH tab: 1-finger paints/erases brush strokes, 2-finger pinch zooms/pans.
        // - OPTICS tab with light nodes: 1-finger drags nodes, 2-finger pinch zooms/pans.
        // - STAMP tab: 1-finger drags date stamp.
        // - Other tabs: 2-finger pinch zooms/pans (double-tap resets/toggles), 1-finger hold compares.
        val isCropTab = uiState.selectedTab == EditorTab.CROP && !uiState.isExporting
        val isRetouchTab = uiState.selectedTab == EditorTab.RETOUCH && !uiState.isExporting
        val isOpticsLightsMode = uiState.selectedTab == EditorTab.OPTICS &&
            uiState.editingState.optics.lightNodes.isNotEmpty() &&
            !uiState.isExporting
        val dragStampActive = uiState.selectedTab == EditorTab.STAMP &&
            uiState.editingState.dateStampEnabled &&
            !uiState.isExporting
        val previewWidthPx = uiState.sourceBitmap?.width?.toFloat() ?: 0f
        val previewHeightPx = uiState.sourceBitmap?.height?.toFloat() ?: 0f
        var previewZoom by remember(uiState.mediaItem?.id) { mutableFloatStateOf(1f) }
        var previewPan by remember(uiState.mediaItem?.id) { mutableStateOf(Offset.Zero) }
        val applyPinchTransform: (Float, Offset) -> Unit = { zoomDelta, panDelta ->
            val nextZoom = (previewZoom * zoomDelta).coerceIn(1f, 4f)
            previewZoom = nextZoom
            previewPan = if (nextZoom <= 1.01f) Offset.Zero else previewPan + panDelta
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clipToBounds()
                .pointerInput(isCropTab, isRetouchTab, isOpticsLightsMode, dragStampActive, previewWidthPx, previewHeightPx) {
                    if (isCropTab || isRetouchTab || isOpticsLightsMode) {
                        // Do NOT attach tap-hold Before/After when cropping, retouching, or dragging light nodes.
                        detectTransformGestures { _, pan, zoom, _ ->
                            if (abs(zoom - 1f) > 0.001f || previewZoom > 1.01f) {
                                applyPinchTransform(zoom, pan)
                            }
                        }
                    } else if (dragStampActive && previewWidthPx > 0f && previewHeightPx > 0f) {
                        detectDragGestures(
                            onDragEnd = { viewModel.commitDateStampGesture() },
                            onDragCancel = { viewModel.commitDateStampGesture() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val boxW = size.width.toFloat().coerceAtLeast(1f)
                                val boxH = size.height.toFloat().coerceAtLeast(1f)
                                val imgAspect = previewWidthPx / previewHeightPx
                                val boxAspect = boxW / boxH
                                val fittedW: Float
                                val fittedH: Float
                                if (imgAspect > boxAspect) {
                                    fittedW = boxW
                                    fittedH = (boxW / imgAspect).coerceAtLeast(1f)
                                } else {
                                    fittedH = boxH
                                    fittedW = (boxH * imgAspect).coerceAtLeast(1f)
                                }
                                viewModel.dragDateStampBy(
                                    deltaXFraction = dragAmount.x / (fittedW * previewZoom),
                                    deltaYFraction = dragAmount.y / (fittedH * previewZoom),
                                )
                            },
                        )
                    } else {
                        detectTapGestures(
                            onDoubleTap = {
                                if (previewZoom > 1.05f) {
                                    previewZoom = 1f
                                    previewPan = Offset.Zero
                                } else {
                                    previewZoom = 2.5f
                                }
                            },
                            onPress = {
                                viewModel.setComparingOriginal(true)
                                tryAwaitRelease()
                                viewModel.setComparingOriginal(false)
                            },
                        )
                    }
                }
                .pointerInput(isCropTab, isRetouchTab, isOpticsLightsMode, dragStampActive) {
                    if (!isCropTab && !isRetouchTab && !isOpticsLightsMode && !dragStampActive) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            if (abs(zoom - 1f) > 0.002f || previewZoom > 1.01f) {
                                applyPinchTransform(zoom, pan)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val activeBitmap = if (uiState.isComparingOriginal) {
                uiState.sourceBitmap
            } else {
                uiState.previewBitmap
            }

            when {
                uiState.isLoading -> CircularProgressIndicator(color = LumaAccent)
                activeBitmap != null && !activeBitmap.isRecycled -> {
                    val cropModeActive = isCropTab && !uiState.isComparingOriginal
                    val retouchOverlayActive = isRetouchTab && !uiState.isComparingOriginal
                    val opticsOverlayActive = isOpticsLightsMode && !uiState.isComparingOriginal
                    val imgAspect = (activeBitmap.width.toFloat() / activeBitmap.height.coerceAtLeast(1).toFloat())
                        .coerceIn(0.3f, 3.5f)
                    if (cropModeActive) {
                        Box(
                            modifier = Modifier
                                .aspectRatio(imgAspect)
                                .graphicsLayer {
                                    scaleX = previewZoom
                                    scaleY = previewZoom
                                    translationX = previewPan.x
                                    translationY = previewPan.y
                                }
                                .clip(RoundedCornerShape(14.dp)),
                        ) {
                            Image(
                                bitmap = activeBitmap.asImageBitmap(),
                                contentDescription = "Crop preview",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            InteractiveCropOverlay(
                                crop = uiState.editingState.composition.crop,
                                onCropChanged = viewModel::updateCropRect,
                                onCommit = viewModel::commitSliderGesture,
                                onPinchTransform = applyPinchTransform,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else if (retouchOverlayActive) {
                        Box(
                            modifier = Modifier
                                .aspectRatio(imgAspect)
                                .graphicsLayer {
                                    scaleX = previewZoom
                                    scaleY = previewZoom
                                    translationX = previewPan.x
                                    translationY = previewPan.y
                                }
                                .clip(RoundedCornerShape(14.dp)),
                        ) {
                            Image(
                                bitmap = activeBitmap.asImageBitmap(),
                                contentDescription = "Retouch preview",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            InteractiveRetouchOverlay(
                                strokes = uiState.editingState.retouch.strokes,
                                activeTool = uiState.activeRetouchTool,
                                eraserActive = uiState.retouchEraserActive,
                                brushSize = uiState.retouchBrushSize,
                                strength = uiState.retouchStrength,
                                enabled = !uiState.isExporting,
                                onCommitStroke = viewModel::commitRetouchStroke,
                                onEraseAt = viewModel::eraseRetouchStrokeAt,
                                onPinchTransform = applyPinchTransform,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else if (opticsOverlayActive) {
                        Box(
                            modifier = Modifier
                                .aspectRatio(imgAspect)
                                .graphicsLayer {
                                    scaleX = previewZoom
                                    scaleY = previewZoom
                                    translationX = previewPan.x
                                    translationY = previewPan.y
                                }
                                .clip(RoundedCornerShape(14.dp)),
                        ) {
                            Image(
                                bitmap = activeBitmap.asImageBitmap(),
                                contentDescription = "Edited photo preview",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            InteractiveLightNodesOverlay(
                                nodes = uiState.editingState.optics.lightNodes,
                                selectedNodeId = uiState.selectedLightNodeId,
                                onSelectNode = viewModel::selectLightNode,
                                onMoveNode = viewModel::moveLightNode,
                                onCommit = viewModel::commitSliderGesture,
                                onPinchTransform = applyPinchTransform,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else {
                        Image(
                            bitmap = activeBitmap.asImageBitmap(),
                            contentDescription = "Edited photo preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = previewZoom
                                    scaleY = previewZoom
                                    translationX = previewPan.x
                                    translationY = previewPan.y
                                }
                                .clip(RoundedCornerShape(14.dp)),
                        )
                    }
                }
                else -> Text(
                    text = uiState.errorMessage ?: "Unable to load photo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LumaGreyPrimary,
                )
            }

            // Reset zoom pill whenever zoomed in
            if (previewZoom > 1.05f && !uiState.isExporting) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(LumaBlack.copy(alpha = 0.72f))
                        .border(1.dp, LumaAccent.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .clickable {
                            previewZoom = 1f
                            previewPan = Offset.Zero
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1fx · RESET", previewZoom),
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaAccent,
                    )
                }
            }

            // Before/After badge when pressed
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.isComparingOriginal,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(LumaBlack.copy(alpha = 0.72f))
                        .border(1.dp, LumaOutline, RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "BEFORE",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaAccent,
                    )
                }
            }

            // Subtle compare hint icon in bottom-right corner
            if (uiState.sourceBitmap != null && !uiState.isLoading && !uiState.isExporting) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(LumaBlack.copy(alpha = 0.65f))
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Compare,
                        contentDescription = "Hold to compare",
                        tint = LumaWhite,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = when {
                            isRetouchTab -> if (uiState.retouchEraserActive) "ERASE" else "PAINT"
                            dragStampActive || isOpticsLightsMode -> "DRAG"
                            isCropTab -> "PINCH"
                            else -> "HOLD"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isRetouchTab || dragStampActive || isOpticsLightsMode || isCropTab) LumaAccent else LumaWhite,
                    )
                }
            }

            // Saved success notice with optional guarded VIEW action
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.savedNotice != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp),
            ) {
                val notice = uiState.savedNotice
                val completed = uiState.exportState as? ExportState.Completed
                if (notice != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(LumaBlack.copy(alpha = 0.86f))
                            .border(1.dp, LumaAccent.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaAccent,
                        )
                        if (completed != null) {
                            Text(
                                text = "VIEW",
                                style = MaterialTheme.typography.labelSmall,
                                color = LumaWhite,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        viewModel.requestNavigation(
                                            target = PendingEditorNavigation.OpenMedia(completed.mediaId),
                                            onProceed = onNavigateOut,
                                        )
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            // Error notice (never silently swallowed)
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.errorMessage != null && uiState.sourceBitmap != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp),
            ) {
                uiState.errorMessage?.let { error ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(LumaBlack.copy(alpha = 0.90f))
                            .border(1.dp, LumaErrorAccent.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaErrorAccent,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss error",
                            tint = LumaGreyPrimary,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable(onClick = viewModel::dismissNotice),
                        )
                    }
                }
            }

            // Full-resolution export progress overlay
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.isExporting,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(LumaBlack.copy(alpha = 0.58f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(LumaCharcoal)
                            .border(1.dp, LumaOutline, RoundedCornerShape(18.dp))
                            .padding(horizontal = 24.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            color = LumaAccent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = "Exporting full resolution…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LumaWhite,
                        )
                        Text(
                            text = "CANCEL",
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaGreyPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = viewModel::cancelExport)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        // Bottom tools panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(LumaCharcoal)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.FILTERS) {
                FilterStrip(
                    presets = uiState.availableFilters,
                    selectedPresetId = uiState.editingState.presetId,
                    intensity = uiState.editingState.intensity,
                    favoriteIds = uiState.favoriteFilterIds,
                    recentIds = uiState.recentFilterIds,
                    thumbnailSource = uiState.sourceBitmap,
                    thumbnailGenerator = thumbnailGenerator,
                    onPresetSelected = viewModel::selectFilter,
                    onIntensityChanged = viewModel::setFilterIntensity,
                    onToggleFavorite = viewModel::toggleFavoriteFilter,
                    onImportLut = viewModel::importCustomLut,
                    onDeleteCustomLut = { preset -> viewModel.deleteCustomLut(preset.id) },
                    userLookTagsById = uiState.userLookTagsById,
                    onSaveLookClick = { viewModel.setShowSaveLookDialog(true) },
                    onDeleteUserLook = { preset -> viewModel.deleteUserLook(preset.id) },
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.STAMP) {
                DateStampStudioPanel(
                    enabled = uiState.editingState.dateStampEnabled,
                    config = uiState.editingState.dateStampConfig,
                    savedPresets = uiState.savedDateStampPresets,
                    captureTimestampMs = uiState.effectiveCaptureTimestampMs,
                    isExporting = uiState.isExporting,
                    onToggleEnabled = viewModel::toggleDateStamp,
                    onSelectPreset = viewModel::selectDateStampPreset,
                    onUpdateConfig = viewModel::updateDateStampConfig,
                    onCommitGesture = viewModel::commitDateStampGesture,
                    onResetToPreset = viewModel::resetDateStampToPreset,
                    onSavePreset = viewModel::saveCustomDateStampPreset,
                    onDeleteSavedPreset = viewModel::deleteCustomDateStampPreset,
                    onToggleGps = { enable ->
                        if (
                            enable &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            !LocationCoordinatesProvider.hasMediaLocationPermission(context)
                        ) {
                            mediaLocationLauncher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                        } else {
                            viewModel.togglePhotoExifGps(enable)
                        }
                    },
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.CURVES) {
                CurveEditorPanel(
                    curves = uiState.editingState.curves,
                    enabled = !uiState.isExporting,
                    onCurvesChanged = viewModel::setCurves,
                    onGestureFinished = viewModel::commitSliderGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.HSL) {
                HslMixerPanel(
                    mixer = uiState.editingState.hslMixer,
                    enabled = !uiState.isExporting,
                    onMixerChanged = viewModel::setHslMixer,
                    onGestureFinished = viewModel::commitSliderGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.GRADE) {
                ColorGradingPanel(
                    grading = uiState.editingState.colorGrading,
                    enabled = !uiState.isExporting,
                    onGradingChanged = viewModel::setColorGrading,
                    onGestureFinished = viewModel::commitSliderGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.OPTICS) {
                OpticsPanel(
                    optics = uiState.editingState.optics,
                    selectedNodeId = uiState.selectedLightNodeId,
                    enabled = !uiState.isExporting,
                    onOpticsChanged = viewModel::updateOptics,
                    onAddNode = viewModel::addLightNode,
                    onSelectNode = viewModel::selectLightNode,
                    onUpdateSelectedNode = viewModel::updateSelectedLightNode,
                    onDeleteNode = viewModel::deleteLightNode,
                    onResetOptics = viewModel::resetOptics,
                    onCommitGesture = viewModel::commitSliderGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.RETOUCH) {
                RetouchPanel(
                    retouch = uiState.editingState.retouch,
                    activeTool = uiState.activeRetouchTool,
                    eraserActive = uiState.retouchEraserActive,
                    brushSize = uiState.retouchBrushSize,
                    strength = uiState.retouchStrength,
                    enabled = !uiState.isExporting,
                    onSelectTool = viewModel::selectRetouchTool,
                    onToggleEraser = viewModel::setRetouchEraserActive,
                    onBrushSizeChanged = viewModel::setRetouchBrushSize,
                    onStrengthChanged = viewModel::setRetouchStrength,
                    onUndoLastStroke = viewModel::undoLastRetouchStroke,
                    onClearAll = viewModel::clearRetouchStrokes,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.CROP) {
                CropPanel(
                    composition = uiState.editingState.composition,
                    enabled = !uiState.isExporting,
                    onSelectAspect = viewModel::selectCropAspect,
                    onRotate90 = viewModel::rotateQuarterTurn,
                    onFlipHorizontal = viewModel::toggleFlipHorizontal,
                    onFlipVertical = viewModel::toggleFlipVertical,
                    onStraightenChanged = { deg -> viewModel.updateCompositionSlider("Straighten") { it.copy(straightenDegrees = deg) } },
                    onPerspectiveXChanged = { px -> viewModel.updateCompositionSlider("Perspective H") { it.copy(perspectiveX = px) } },
                    onPerspectiveYChanged = { py -> viewModel.updateCompositionSlider("Perspective V") { it.copy(perspectiveY = py) } },
                    onCornerRadiusChanged = { r -> viewModel.updateCompositionSlider("Corners") { it.copy(cornerRadiusFraction = r) } },
                    onReset = viewModel::resetComposition,
                    onCommitGesture = viewModel::commitSliderGesture,
                )
            }

            AnimatedVisibility(visible = uiState.selectedTab == EditorTab.FRAME) {
                FramePanel(
                    frame = uiState.editingState.frame,
                    enabled = !uiState.isExporting,
                    onFrameChanged = viewModel::updateFrame,
                    onCommitGesture = viewModel::commitSliderGesture,
                )
            }

            AnimatedVisibility(
                visible = uiState.selectedTab == EditorTab.LIGHT ||
                    uiState.selectedTab == EditorTab.COLOR ||
                    uiState.selectedTab == EditorTab.EFFECTS,
            ) {
                val adjList = EditorAdjustment.entries.filter { it.tab == uiState.selectedTab }
                val activeAdj = uiState.selectedAdjustment
                val currentVal = viewModel.getAdjustmentValue(activeAdj, uiState.editingState)
                val isAtDefault = abs(currentVal - activeAdj.defaultValue) <= EditingState.DEFAULT_FLOAT_EPSILON

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = activeAdj.label.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaGreyPrimary,
                        )
                        Text(
                            text = String.format(Locale.US, "%+.2f", if (isAtDefault) 0f else currentVal),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isAtDefault) LumaWhite else LumaAccent,
                            modifier = Modifier.clickable {
                                viewModel.setAdjustmentValue(activeAdj, activeAdj.defaultValue)
                                viewModel.commitSliderGesture()
                            },
                        )
                    }

                    Slider(
                        value = currentVal,
                        onValueChange = { viewModel.setAdjustmentValue(activeAdj, it) },
                        onValueChangeFinished = viewModel::commitSliderGesture,
                        valueRange = activeAdj.min..activeAdj.max,
                        enabled = !uiState.isExporting,
                        modifier = Modifier.padding(horizontal = 18.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = LumaWhite,
                            activeTrackColor = LumaAccent,
                            inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                        ),
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(adjList) { adj ->
                            val isSelected = adj == activeAdj
                            val adjVal = viewModel.getAdjustmentValue(adj, uiState.editingState)
                            val modified = abs(adjVal - adj.defaultValue) > EditingState.DEFAULT_FLOAT_EPSILON
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isSelected) LumaAccentSoft else LumaSurface)
                                    .border(
                                        width = 1.dp,
                                        color = when {
                                            isSelected -> LumaAccent
                                            modified -> LumaAccent.copy(alpha = 0.45f)
                                            else -> LumaOutline
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                    )
                                    .clickable { viewModel.selectAdjustment(adj) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = adj.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) LumaAccent else LumaWhite,
                                )
                            }
                        }

                        if (uiState.selectedTab == EditorTab.EFFECTS) {
                            item {
                                val stampOn = uiState.editingState.dateStampEnabled
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (stampOn) LumaAccentSoft else LumaSurface)
                                        .border(
                                            width = 1.dp,
                                            color = if (stampOn) LumaAccent else LumaOutline,
                                            shape = RoundedCornerShape(14.dp),
                                        )
                                        .clickable(enabled = !uiState.isExporting, onClick = viewModel::toggleDateStamp)
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoFixHigh,
                                        contentDescription = null,
                                        tint = if (stampOn) LumaAccent else LumaGreyPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = "Date Stamp",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (stampOn) LumaAccent else LumaWhite,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Scrollable tab switcher supporting all Pro Color + Film Lab tabs cleanly on any phone width
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(EditorTab.entries) { tab ->
                    val isSelected = tab == uiState.selectedTab
                    Text(
                        text = tab.label.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) LumaAccent else LumaGreySecondary,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) LumaAccentSoft else LumaCharcoal)
                            .clickable { viewModel.selectTab(tab) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }

    if (uiState.showExportSheet) {
        ExportStudioDialog(
            options = uiState.exportOptions,
            hasAlphaCorners = uiState.editingState.composition.cornerRadiusFraction > 0.001f,
            sourceHasGainmap = uiState.sourceHasUltraHdr,
            hasFrame = uiState.editingState.frame.isEnabled,
            ultraHdrPlatformSupported = UltraHdrSupport.isPlatformSupported,
            onOptionsChanged = viewModel::updateExportOptions,
            onConfirmExport = viewModel::exportCopy,
            onDismiss = { viewModel.setShowExportSheet(false) },
        )
    }

    if (uiState.showHistorySheet) {
        HistorySheetDialog(
            entries = uiState.historyEntries,
            activeIndex = uiState.activeHistoryIndex,
            onJumpTo = viewModel::jumpToHistory,
            onDismiss = { viewModel.setShowHistorySheet(false) },
        )
    }

    if (uiState.showSaveLookDialog) {
        SaveUserLookDialog(
            onSave = viewModel::saveCurrentAsUserLook,
            onDismiss = { viewModel.setShowSaveLookDialog(false) },
        )
    }

    if (uiState.showDiscardDialog) {
        DiscardChangesDialog(
            onKeepEditing = viewModel::dismissDiscardDialog,
            onDiscardChanges = {
                val target = viewModel.confirmDiscardChanges()
                if (target != null) {
                    onNavigateOut(target)
                }
            },
        )
    }
}

@Composable
private fun DiscardChangesDialog(
    onKeepEditing: () -> Unit,
    onDiscardChanges: () -> Unit,
) {
    Dialog(
        onDismissRequest = onKeepEditing,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(LumaCharcoal)
                .border(1.dp, LumaOutline, RoundedCornerShape(22.dp))
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Discard changes?",
                style = MaterialTheme.typography.titleMedium,
                color = LumaWhite,
            )
            Text(
                text = "You have unsaved edits. If you leave now, your changes will be lost.",
                style = MaterialTheme.typography.bodyMedium,
                color = LumaGreyPrimary,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, LumaErrorAccent.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                        .clickable(onClick = onDiscardChanges)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Discard Changes",
                        style = MaterialTheme.typography.labelLarge,
                        color = LumaErrorAccent,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(LumaWhite)
                        .clickable(onClick = onKeepEditing)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Keep Editing",
                        style = MaterialTheme.typography.labelLarge,
                        color = LumaBlack,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(LumaSurface)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) LumaWhite else LumaGreySecondary.copy(alpha = 0.35f),
            modifier = Modifier.size(19.dp),
        )
    }
}
