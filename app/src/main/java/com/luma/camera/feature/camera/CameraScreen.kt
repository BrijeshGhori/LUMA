package com.luma.camera.feature.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.camera.core.graphics.FilterThumbnailGenerator
import com.luma.camera.core.permissions.LocationCoordinatesProvider
import com.luma.camera.core.permissions.PermissionManager
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.CaptureMode
import com.luma.camera.feature.gallery.GalleryShortcut
import com.luma.camera.ui.components.CameraErrorBanner
import com.luma.camera.ui.components.CameraSettingsSheet
import com.luma.camera.ui.components.CameraTopControlBar
import com.luma.camera.ui.components.ExposureSlider
import com.luma.camera.ui.components.FilterStrip
import com.luma.camera.ui.components.ModeSelector
import com.luma.camera.ui.components.PermissionScreen
import com.luma.camera.ui.components.RecordingBadge
import com.luma.camera.ui.components.ShutterButton
import com.luma.camera.ui.components.VideoSettingsBar
import com.luma.camera.ui.components.ZoomControl
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaSurfaceTranslucent
import com.luma.camera.ui.theme.LumaWhite
import kotlinx.coroutines.delay

@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    thumbnailGenerator: FilterThumbnailGenerator,
    onOpenGallery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val snapshotHandle = remember { PreviewSnapshotHandle() }
    var filterThumbSource by remember { mutableStateOf<Bitmap?>(null) }

    var hasCapturePermissions by remember {
        mutableStateOf(
            PermissionManager.hasCameraPermission(context) &&
                PermissionManager.hasStorageWritePermission(context),
        )
    }
    var permissionRequestedOnce by remember { mutableStateOf(false) }
    var isPermanentlyDenied by remember { mutableStateOf(false) }
    var showShutterFlash by remember { mutableStateOf(false) }

    val capturePermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        permissionRequestedOnce = true
        val cameraGranted = results[PermissionManager.CAMERA]
            ?: PermissionManager.hasCameraPermission(context)
        val storageGranted = if (PermissionManager.requiresLegacyStoragePermission()) {
            results[PermissionManager.LEGACY_WRITE_STORAGE]
                ?: PermissionManager.hasStorageWritePermission(context)
        } else {
            true
        }
        hasCapturePermissions = cameraGranted && storageGranted

        if (!hasCapturePermissions) {
            val activity = context as? Activity
            val canShowCameraRationale = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, PermissionManager.CAMERA)
            } ?: false
            val canShowStorageRationale = if (PermissionManager.requiresLegacyStoragePermission()) {
                activity?.let {
                    ActivityCompat.shouldShowRequestPermissionRationale(
                        it,
                        PermissionManager.LEGACY_WRITE_STORAGE,
                    )
                } ?: false
            } else {
                false
            }
            isPermanentlyDenied = !canShowCameraRationale && !canShowStorageRationale
            viewModel.onPermissionRevoked()
        } else {
            isPermanentlyDenied = false
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.startVideoRecording(
            withAudio = granted,
            showAudioDeniedNotice = !granted,
        )
    }

    val captureLocationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.setDateStampIncludeGps(granted, context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = PermissionManager.hasCameraPermission(context) &&
                    PermissionManager.hasStorageWritePermission(context)
                if (granted != hasCapturePermissions) {
                    hasCapturePermissions = granted
                    if (!granted) {
                        viewModel.onPermissionRevoked()
                    } else {
                        isPermanentlyDenied = false
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (!hasCapturePermissions && !permissionRequestedOnce) {
            capturePermissionsLauncher.launch(PermissionManager.initialCapturePermissions())
        }
    }

    LaunchedEffect(hasCapturePermissions, lifecycleOwner) {
        if (hasCapturePermissions) {
            viewModel.bindCamera(lifecycleOwner)
        }
    }

    // Grab a single real viewfinder snapshot whenever the filter carousel opens
    // so every preset card renders an actual GPU-processed preview smoothly.
    LaunchedEffect(uiState.isFilterStripVisible) {
        if (uiState.isFilterStripVisible) {
            val snap = snapshotHandle.captureSmallBitmap(maxSidePx = 144)
            if (snap != null) {
                thumbnailGenerator.clearIfSourceChanged(snap.generationId)
                filterThumbSource = snap
            }
        }
    }

    LaunchedEffect(uiState.shutterPulseToken) {
        if (uiState.shutterPulseToken > 0L) {
            showShutterFlash = true
            delay(100L)
            showShutterFlash = false
        }
    }

    LaunchedEffect(uiState.statusNotice) {
        if (uiState.statusNotice != null) {
            delay(3500L)
            viewModel.dismissNotice()
        }
    }

    if (!hasCapturePermissions) {
        PermissionScreen(
            isPermanentlyDenied = isPermanentlyDenied,
            needsLegacyStorage = PermissionManager.requiresLegacyStoragePermission(),
            onRequestPermission = {
                capturePermissionsLauncher.launch(PermissionManager.initialCapturePermissions())
            },
            onOpenSettings = { openAppSettings(context) },
            modifier = modifier,
        )
        return
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Lock orientation while recording video so accidental tilts never re-layout mid-clip.
    DisposableEffect(uiState.isRecordingVideo) {
        val activity = context as? Activity
        if (activity != null) {
            activity.requestedOrientation = if (uiState.isRecordingVideo) {
                ActivityInfo.SCREEN_ORIENTATION_LOCKED
            } else {
                ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            }
        }
        onDispose {
            if (uiState.isRecordingVideo) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            }
        }
    }

    val onShutterClick: () -> Unit = {
        when (uiState.mode) {
            CaptureMode.PHOTO -> viewModel.capturePhoto()
            CaptureMode.VIDEO -> {
                if (uiState.isRecordingVideo) {
                    viewModel.stopVideoRecording()
                } else if (uiState.recordAudioEnabled &&
                    !PermissionManager.hasAudioPermission(context)
                ) {
                    audioPermissionLauncher.launch(PermissionManager.RECORD_AUDIO)
                } else {
                    viewModel.startVideoRecording(withAudio = uiState.recordAudioEnabled)
                }
            }
        }
    }

    val viewfinderContent: @Composable (Modifier) -> Unit = { containerModifier ->
        Box(
            modifier = containerModifier,
            contentAlignment = Alignment.Center,
        ) {
            val previewModifier = when (uiState.aspectRatio) {
                AspectRatioOption.RATIO_16_9 -> Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(22.dp))
                AspectRatioOption.RATIO_4_3 -> if (isLandscape) {
                    Modifier
                        .fillMaxHeight()
                        .aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(22.dp))
                } else {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(22.dp))
                }
                AspectRatioOption.RATIO_1_1 -> if (isLandscape) {
                    Modifier
                        .fillMaxHeight()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(22.dp))
                } else {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(22.dp))
                }
                AspectRatioOption.RATIO_2_39_1 -> Modifier
                    .fillMaxWidth()
                    .aspectRatio(2.39f)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, LumaAccent.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
            }

            Box(contentAlignment = Alignment.Center) {
                CameraPreviewView(
                    showGrid = uiState.showGrid,
                    snapshotHandle = snapshotHandle,
                    onSurfaceProviderReady = viewModel::attachPreviewSurface,
                    onScaleZoom = viewModel::scaleZoomBy,
                    onFocusPoint = viewModel::focusOnPoint,
                    onDisplayRotationChanged = viewModel::updatePreviewDisplayRotation,
                    modifier = previewModifier,
                )

                androidx.compose.animation.AnimatedVisibility(
                    visible = showShutterFlash,
                    enter = fadeIn(animationSpec = tween(40)),
                    exit = fadeOut(animationSpec = tween(130)),
                ) {
                    Box(
                        modifier = previewModifier.background(LumaBlack.copy(alpha = 0.72f)),
                    )
                }
            }

            // Top viewfinder pills: Video resolution/FPS/mic, REC indicator, errors
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnimatedVisibility(
                    visible = uiState.mode == CaptureMode.VIDEO && !uiState.isRecordingVideo,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    VideoSettingsBar(
                        videoQualityLabel = uiState.capabilities.activeVideoQualityLabel,
                        canCycleVideoQuality = uiState.capabilities.supportedVideoQualities.size > 1,
                        videoFpsLabel = uiState.capabilities.activeVideoFpsLabel,
                        canCycleVideoFps = uiState.capabilities.supportedVideoFps.size > 1,
                        recordAudioEnabled = uiState.recordAudioEnabled,
                        onVideoQualityClick = { viewModel.cycleVideoQuality(lifecycleOwner) },
                        onVideoFpsClick = { viewModel.cycleVideoFps(lifecycleOwner) },
                        onAudioClick = viewModel::toggleAudioEnabled,
                    )
                }

                AnimatedVisibility(
                    visible = uiState.isRecordingVideo,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    RecordingBadge(durationMs = uiState.recordingDurationMs)
                }

                AnimatedVisibility(
                    visible = uiState.isFinalizingCinemaVideo,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(LumaSurfaceTranslucent)
                            .border(1.dp, LumaAccent.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            color = LumaAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Finalizing 2.39:1…",
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaAccent,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = uiState.errorMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    uiState.errorMessage?.let { message ->
                        CameraErrorBanner(
                            message = message,
                            onDismiss = viewModel::dismissError,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = uiState.statusNotice != null && uiState.errorMessage == null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    uiState.statusNotice?.let { notice ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(LumaSurfaceTranslucent)
                                .border(1.dp, LumaOutline, RoundedCornerShape(18.dp))
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.labelMedium,
                                color = LumaGreyPrimary,
                            )
                        }
                    }
                }
            }

            // Bottom viewfinder overlay: Exposure slider, Zoom pills, Filter Carousel
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AnimatedVisibility(
                    visible = uiState.isExposurePanelVisible && uiState.capabilities.isExposureSupported,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    ExposureSlider(
                        exposureIndex = uiState.exposureIndex,
                        minIndex = uiState.capabilities.exposureMinIndex,
                        maxIndex = uiState.capabilities.exposureMaxIndex,
                        stepEv = uiState.capabilities.exposureStepEv,
                        onExposureChanged = viewModel::setExposureIndex,
                        onReset = viewModel::resetExposure,
                    )
                }

                ZoomControl(
                    currentZoom = uiState.zoomRatio,
                    quickStops = uiState.capabilities.quickZoomStops,
                    onZoomSelected = viewModel::setZoomRatio,
                )

                AnimatedVisibility(
                    visible = uiState.isFilterStripVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    FilterStrip(
                        presets = uiState.availableFilters,
                        selectedPresetId = uiState.selectedFilterId,
                        intensity = uiState.filterIntensity,
                        favoriteIds = uiState.favoriteFilterIds,
                        recentIds = uiState.recentFilterIds,
                        thumbnailSource = filterThumbSource,
                        thumbnailGenerator = thumbnailGenerator,
                        onPresetSelected = { preset -> viewModel.selectFilter(preset, lifecycleOwner) },
                        onIntensityChanged = viewModel::setFilterIntensity,
                        onToggleFavorite = viewModel::toggleFavoriteFilter,
                        onImportLut = { uri -> viewModel.importCustomLut(uri, lifecycleOwner) },
                        onDeleteCustomLut = { preset -> viewModel.deleteCustomLut(preset.id, lifecycleOwner) },
                        userLookTagsById = uiState.userLookTagsById,
                        isVideoMode = uiState.mode == CaptureMode.VIDEO,
                    )
                }
            }
        }
    }

    if (isLandscape) {
        // Cinema landscape layout: slim left utility rail, full-width 2.39:1 viewfinder, right shutter rail.
        Row(
            modifier = modifier
                .fillMaxSize()
                .background(LumaBlack)
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LandscapeLeftRail(
                mode = uiState.mode,
                hasFlashUnit = uiState.capabilities.hasFlashUnit,
                flashMode = uiState.flashMode,
                isTorchEnabled = uiState.isTorchEnabled,
                aspectRatioLabel = uiState.aspectRatio.label,
                isCinemaScope = uiState.aspectRatio == AspectRatioOption.RATIO_2_39_1,
                canSwitchCamera = uiState.capabilities.canSwitchCamera,
                isRecording = uiState.isRecordingVideo,
                onFlashClick = viewModel::onFlashButtonClicked,
                onAspectRatioClick = viewModel::cycleAspectRatio,
                onSettingsClick = viewModel::toggleSettingsSheet,
                onSwitchCameraClick = { viewModel.switchLens(lifecycleOwner) },
            )

            viewfinderContent(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = 6.dp),
            )

            Column(
                modifier = Modifier
                    .width(96.dp)
                    .fillMaxHeight()
                    .background(LumaBlack)
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (uiState.mode == CaptureMode.PHOTO) "PHOTO" else "VIDEO",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(LumaSurface)
                            .border(1.dp, LumaAccent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                            .clickable(enabled = !uiState.isRecordingVideo) {
                                val next = if (uiState.mode == CaptureMode.PHOTO) {
                                    CaptureMode.VIDEO
                                } else {
                                    CaptureMode.PHOTO
                                }
                                viewModel.selectMode(next, lifecycleOwner)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DeckIconButton(
                        icon = Icons.Rounded.Exposure,
                        contentDescription = "Exposure",
                        isActive = uiState.isExposurePanelVisible,
                        enabled = uiState.capabilities.isExposureSupported,
                        onClick = viewModel::toggleExposurePanel,
                    )

                    ShutterButton(
                        mode = uiState.mode,
                        isRecording = uiState.isRecordingVideo,
                        isBusy = uiState.isCapturingPhoto,
                        enabled = uiState.isCameraBound,
                        onClick = onShutterClick,
                    )

                    DeckIconButton(
                        icon = Icons.Rounded.AutoAwesome,
                        contentDescription = "Filters",
                        isActive = uiState.isFilterStripVisible || uiState.selectedFilterId != "original",
                        enabled = true,
                        onClick = viewModel::toggleFilterStrip,
                    )
                }

                GalleryShortcut(
                    latestMedia = uiState.latestMedia,
                    enabled = !uiState.isRecordingVideo,
                    onClick = onOpenGallery,
                )
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(LumaBlack),
        ) {
            // Top minimal camera bar
            CameraTopControlBar(
                mode = uiState.mode,
                hasFlashUnit = uiState.capabilities.hasFlashUnit,
                flashMode = uiState.flashMode,
                isTorchEnabled = uiState.isTorchEnabled,
                isHdrSupported = uiState.capabilities.isHdrSupported,
                aspectRatioLabel = uiState.aspectRatio.label,
                canSwitchCamera = uiState.capabilities.canSwitchCamera,
                isRecording = uiState.isRecordingVideo,
                onFlashClick = viewModel::onFlashButtonClicked,
                onAspectRatioClick = viewModel::cycleAspectRatio,
                onSettingsClick = viewModel::toggleSettingsSheet,
                onSwitchCameraClick = { viewModel.switchLens(lifecycleOwner) },
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
            )

            // Viewfinder area occupying most of the screen
            viewfinderContent(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )

            // Bottom control deck
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LumaBlack)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(top = 12.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ModeSelector(
                    selectedMode = uiState.mode,
                    enabled = !uiState.isRecordingVideo,
                    onModeSelected = { mode -> viewModel.selectMode(mode, lifecycleOwner) },
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GalleryShortcut(
                        latestMedia = uiState.latestMedia,
                        enabled = !uiState.isRecordingVideo,
                        onClick = onOpenGallery,
                    )

                    DeckIconButton(
                        icon = Icons.Rounded.Exposure,
                        contentDescription = "Exposure",
                        isActive = uiState.isExposurePanelVisible,
                        enabled = uiState.capabilities.isExposureSupported,
                        onClick = viewModel::toggleExposurePanel,
                    )

                    ShutterButton(
                        mode = uiState.mode,
                        isRecording = uiState.isRecordingVideo,
                        isBusy = uiState.isCapturingPhoto,
                        enabled = uiState.isCameraBound,
                        onClick = onShutterClick,
                    )

                    DeckIconButton(
                        icon = Icons.Rounded.AutoAwesome,
                        contentDescription = "Filters",
                        isActive = uiState.isFilterStripVisible || uiState.selectedFilterId != "original",
                        enabled = true,
                        onClick = viewModel::toggleFilterStrip,
                    )

                    val canSwitch = uiState.capabilities.canSwitchCamera && !uiState.isRecordingVideo
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(LumaSurface)
                            .border(1.dp, LumaOutline, CircleShape)
                            .clickable(enabled = canSwitch) { viewModel.switchLens(lifecycleOwner) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cameraswitch,
                            contentDescription = "Switch camera",
                            tint = if (canSwitch) LumaWhite else LumaWhite.copy(alpha = 0.3f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }

    if (uiState.isSettingsSheetVisible) {
        CameraSettingsSheet(
            aspectRatio = uiState.aspectRatio,
            showGrid = uiState.showGrid,
            recordAudioEnabled = uiState.recordAudioEnabled,
            dateStampEnabled = uiState.dateStampEnabled,
            dateStampIncludeGps = uiState.dateStampConfig.includeGps,
            selectedDateStampPresetId = uiState.dateStampConfig.presetId,
            savedDateStampPresets = uiState.savedDateStampPresets,
            supportedVideoQualities = uiState.capabilities.supportedVideoQualities,
            selectedVideoQuality = uiState.preferredVideoQuality,
            supportedVideoFps = uiState.capabilities.supportedVideoFps,
            selectedVideoFps = uiState.preferredVideoFps,
            onSelectAspectRatio = viewModel::selectAspectRatio,
            onToggleGrid = viewModel::toggleGrid,
            onToggleAudio = viewModel::toggleAudioEnabled,
            onToggleDateStamp = viewModel::toggleDateStamp,
            onToggleDateStampGps = { enable ->
                if (enable && !LocationCoordinatesProvider.hasLocationPermission(context)) {
                    captureLocationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                    )
                } else {
                    viewModel.setDateStampIncludeGps(enable, context)
                }
            },
            onSelectDateStampPreset = viewModel::selectDateStampPreset,
            onSelectVideoQuality = { option -> viewModel.selectVideoQuality(option, lifecycleOwner) },
            onSelectVideoFps = { option -> viewModel.selectVideoFps(option, lifecycleOwner) },
            onDismiss = viewModel::dismissSettingsSheet,
        )
    }
}

@Composable
private fun LandscapeLeftRail(
    mode: CaptureMode,
    hasFlashUnit: Boolean,
    flashMode: com.luma.camera.domain.model.FlashMode,
    isTorchEnabled: Boolean,
    aspectRatioLabel: String,
    isCinemaScope: Boolean,
    canSwitchCamera: Boolean,
    isRecording: Boolean,
    onFlashClick: () -> Unit,
    onAspectRatioClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onSwitchCameraClick: () -> Unit,
) {
    val flashIcon = when {
        mode == CaptureMode.VIDEO && isTorchEnabled -> Icons.Rounded.FlashOn
        mode == CaptureMode.VIDEO -> Icons.Rounded.FlashOff
        flashMode == com.luma.camera.domain.model.FlashMode.ON -> Icons.Rounded.FlashOn
        flashMode == com.luma.camera.domain.model.FlashMode.AUTO -> Icons.Rounded.FlashAuto
        else -> Icons.Rounded.FlashOff
    }
    val flashActive = if (mode == CaptureMode.VIDEO) isTorchEnabled else flashMode != com.luma.camera.domain.model.FlashMode.OFF

    Column(
        modifier = Modifier
            .width(72.dp)
            .fillMaxHeight()
            .background(LumaBlack)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        DeckIconButton(
            icon = flashIcon,
            contentDescription = if (mode == CaptureMode.VIDEO) "Toggle torch" else "Cycle flash",
            isActive = flashActive && hasFlashUnit,
            enabled = hasFlashUnit,
            onClick = onFlashClick,
        )

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (isCinemaScope) LumaAccent.copy(alpha = 0.16f) else LumaSurface)
                .border(
                    width = 1.dp,
                    color = if (isCinemaScope) LumaAccent else LumaOutline,
                    shape = RoundedCornerShape(12.dp),
                )
                .clickable(enabled = !isRecording, onClick = onAspectRatioClick)
                .padding(horizontal = 7.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = aspectRatioLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (isCinemaScope) LumaAccent else LumaWhite,
                maxLines = 1,
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DeckIconButton(
                icon = Icons.Rounded.Settings,
                contentDescription = "Camera settings",
                isActive = false,
                enabled = !isRecording,
                onClick = onSettingsClick,
            )
            DeckIconButton(
                icon = Icons.Rounded.Cameraswitch,
                contentDescription = "Switch camera",
                isActive = false,
                enabled = canSwitchCamera && !isRecording,
                onClick = onSwitchCameraClick,
            )
        }
    }
}

@Composable
private fun DeckIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(LumaSurface)
            .border(
                width = 1.dp,
                color = if (isActive && enabled) LumaAccent else LumaOutline,
                shape = CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> LumaWhite.copy(alpha = 0.25f)
                isActive -> LumaAccent
                else -> LumaWhite
            },
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
