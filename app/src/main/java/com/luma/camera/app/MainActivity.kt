package com.luma.camera.app

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.luma.camera.feature.camera.CameraScreen
import com.luma.camera.feature.camera.CameraViewModel
import com.luma.camera.feature.editor.EditorScreen
import com.luma.camera.feature.editor.EditorViewModel
import com.luma.camera.feature.editor.PendingEditorNavigation
import com.luma.camera.feature.gallery.GalleryScreen
import com.luma.camera.feature.gallery.GalleryViewModel
import com.luma.camera.feature.gallery.MediaViewerScreen
import com.luma.camera.feature.video.VideoEditorScreen
import com.luma.camera.feature.video.VideoEditorViewModel
import com.luma.camera.ui.theme.LumaTheme

sealed interface LumaRoute {
    data object Camera : LumaRoute
    data object Gallery : LumaRoute
    data class Viewer(val mediaId: Long) : LumaRoute
    data class Editor(val mediaId: Long, val returnToViewer: Boolean = true) : LumaRoute
    data class VideoEditor(val mediaId: Long, val returnToViewer: Boolean = true) : LumaRoute
}

class MainActivity : ComponentActivity() {

    private lateinit var cameraViewModel: CameraViewModel
    private lateinit var galleryViewModel: GalleryViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK),
        )
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val container = (application as LumaApplication).container
        val cameraFactory = CameraViewModel.Factory(
            cameraControllerFactory = container::createCameraController,
            mediaRepository = container.mediaRepository,
            preferencesRepository = container.preferencesRepository,
            userLookRepository = container.userLookRepository,
            filterCatalog = container.filterCatalog,
            customLutRepository = container.customLutRepository,
        )
        cameraViewModel = ViewModelProvider(this, cameraFactory)[CameraViewModel::class.java]

        val galleryFactory = GalleryViewModel.Factory(
            mediaRepository = container.mediaRepository,
            mediaStoreStorage = container.mediaStoreStorage,
        )
        galleryViewModel = ViewModelProvider(this, galleryFactory)[GalleryViewModel::class.java]

        setContent {
            LumaTheme {
                var currentRoute by remember { mutableStateOf<LumaRoute>(LumaRoute.Camera) }
                val galleryState by galleryViewModel.uiState.collectAsStateWithLifecycle()

                // Editors own their own BackHandler to protect unsaved changes without competing handlers.
                BackHandler(
                    enabled = currentRoute !is LumaRoute.Camera &&
                        currentRoute !is LumaRoute.Editor &&
                        currentRoute !is LumaRoute.VideoEditor,
                ) {
                    currentRoute = when (currentRoute) {
                        LumaRoute.Camera -> LumaRoute.Camera
                        LumaRoute.Gallery -> LumaRoute.Camera
                        is LumaRoute.Viewer -> LumaRoute.Gallery
                        is LumaRoute.Editor -> currentRoute
                        is LumaRoute.VideoEditor -> currentRoute
                    }
                }

                Crossfade(
                    targetState = currentRoute,
                    animationSpec = tween(durationMillis = 180),
                    label = "luma_route_transition",
                ) { route ->
                    when (route) {
                        LumaRoute.Camera -> CameraScreen(
                            viewModel = cameraViewModel,
                            thumbnailGenerator = container.thumbnailGenerator,
                            onOpenGallery = { currentRoute = LumaRoute.Gallery },
                        )

                        LumaRoute.Gallery -> GalleryScreen(
                            viewModel = galleryViewModel,
                            onBack = { currentRoute = LumaRoute.Camera },
                            onOpenMedia = { item -> currentRoute = LumaRoute.Viewer(item.id) },
                            backupManager = container.backupManager,
                        )

                        is LumaRoute.Viewer -> MediaViewerScreen(
                            items = galleryState.allItems,
                            initialMediaId = route.mediaId,
                            onBack = { currentRoute = LumaRoute.Gallery },
                            onEditPhoto = { id ->
                                currentRoute = LumaRoute.Editor(mediaId = id, returnToViewer = true)
                            },
                            onEditVideo = { id ->
                                currentRoute = LumaRoute.VideoEditor(mediaId = id, returnToViewer = true)
                            },
                            onToggleFavorite = galleryViewModel::toggleFavorite,
                            onDeleteMedia = galleryViewModel::deleteMedia,
                        )

                        is LumaRoute.Editor -> {
                            val editorViewModel: EditorViewModel = viewModel(
                                key = "editor_${route.mediaId}",
                                factory = EditorViewModel.Factory(
                                    mediaId = route.mediaId,
                                    mediaRepository = container.mediaRepository,
                                    editProjectRepository = container.editProjectRepository,
                                    userLookRepository = container.userLookRepository,
                                    preferencesRepository = container.preferencesRepository,
                                    mediaStoreStorage = container.mediaStoreStorage,
                                    filterEngine = container.editorFilterEngine,
                                    filterCatalog = container.filterCatalog,
                                    customLutRepository = container.customLutRepository,
                                ),
                            )
                            val activeRoute = currentRoute
                            val isActiveEditor = activeRoute is LumaRoute.Editor &&
                                activeRoute.mediaId == route.mediaId
                            EditorScreen(
                                viewModel = editorViewModel,
                                thumbnailGenerator = container.thumbnailGenerator,
                                backHandlerEnabled = isActiveEditor,
                                onNavigateOut = { destination ->
                                    currentRoute = when (destination) {
                                        PendingEditorNavigation.Back -> if (route.returnToViewer) {
                                            LumaRoute.Viewer(route.mediaId)
                                        } else {
                                            LumaRoute.Gallery
                                        }
                                        is PendingEditorNavigation.OpenMedia -> LumaRoute.Viewer(destination.mediaId)
                                    }
                                },
                            )
                        }

                        is LumaRoute.VideoEditor -> {
                            val videoViewModel: VideoEditorViewModel = viewModel(
                                key = "video_editor_${route.mediaId}",
                                factory = VideoEditorViewModel.Factory(
                                    context = applicationContext,
                                    mediaId = route.mediaId,
                                    mediaRepository = container.mediaRepository,
                                    editProjectRepository = container.editProjectRepository,
                                    userLookRepository = container.userLookRepository,
                                    preferencesRepository = container.preferencesRepository,
                                    mediaStoreStorage = container.mediaStoreStorage,
                                    filterCatalog = container.filterCatalog,
                                    customLutRepository = container.customLutRepository,
                                    lutLoader = container.lutLoader,
                                ),
                            )
                            val activeRoute = currentRoute
                            val isActiveVideoEditor = activeRoute is LumaRoute.VideoEditor &&
                                activeRoute.mediaId == route.mediaId
                            VideoEditorScreen(
                                viewModel = videoViewModel,
                                thumbnailGenerator = container.thumbnailGenerator,
                                backHandlerEnabled = isActiveVideoEditor,
                                onNavigateBack = {
                                    currentRoute = if (route.returnToViewer) {
                                        LumaRoute.Viewer(route.mediaId)
                                    } else {
                                        LumaRoute.Gallery
                                    }
                                },
                                onOpenMedia = { exportedId ->
                                    currentRoute = LumaRoute.Viewer(exportedId)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
