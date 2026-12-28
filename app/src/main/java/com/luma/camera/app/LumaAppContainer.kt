package com.luma.camera.app

import android.content.ComponentCallbacks2
import android.content.Context
import com.luma.camera.core.camera.CameraController
import com.luma.camera.core.camera.CameraXController
import com.luma.camera.core.graphics.CubeLutLoader
import com.luma.camera.core.graphics.FilterEngine
import com.luma.camera.core.graphics.FilterThumbnailGenerator
import com.luma.camera.core.graphics.LumaFilterEngine
import com.luma.camera.core.storage.LumaBackupManager
import com.luma.camera.core.storage.MediaStoreStorage
import com.luma.camera.data.database.LumaDatabase
import com.luma.camera.data.datastore.CameraPreferencesDataStore
import com.luma.camera.data.repository.CustomLutRepository
import com.luma.camera.data.repository.DataStorePreferencesRepository
import com.luma.camera.data.repository.LocalEditProjectRepository
import com.luma.camera.data.repository.LocalMediaRepository
import com.luma.camera.data.repository.LocalUserLookRepository
import com.luma.camera.domain.repository.EditProjectRepository
import com.luma.camera.domain.repository.MediaRepository
import com.luma.camera.domain.repository.PreferencesRepository
import com.luma.camera.domain.repository.UserLookRepository
import com.luma.camera.feature.filters.FilterCatalog
import com.luma.camera.feature.filters.LumaFilterCatalog

class LumaAppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: LumaDatabase by lazy { LumaDatabase.create(appContext) }
    val mediaStoreStorage: MediaStoreStorage by lazy { MediaStoreStorage(appContext) }
    val mediaRepository: MediaRepository by lazy { LocalMediaRepository(database.mediaDao()) }
    val editProjectRepository: EditProjectRepository by lazy {
        LocalEditProjectRepository(database.editProjectDao())
    }
    val userLookRepository: UserLookRepository by lazy {
        LocalUserLookRepository(database.userLookDao())
    }
    val backupManager: LumaBackupManager by lazy {
        LumaBackupManager(appContext, userLookRepository, editProjectRepository)
    }
    val preferencesRepository: PreferencesRepository by lazy {
        DataStorePreferencesRepository(CameraPreferencesDataStore(appContext))
    }
    val filterCatalog: FilterCatalog by lazy { LumaFilterCatalog() }
    val lutLoader: CubeLutLoader by lazy { CubeLutLoader(appContext) }
    val customLutRepository: CustomLutRepository by lazy {
        CustomLutRepository(appContext, lutLoader)
    }
    val editorFilterEngine: FilterEngine by lazy { LumaFilterEngine(lutLoader) }
    val thumbnailGenerator: FilterThumbnailGenerator by lazy {
        FilterThumbnailGenerator(editorFilterEngine)
    }

    fun createCameraController(): CameraController =
        CameraXController(
            context = appContext,
            mediaStoreStorage = mediaStoreStorage,
            filterEngine = LumaFilterEngine(lutLoader),
        )

    fun onTrimMemory(level: Int) {
        val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        (editorFilterEngine as? LumaFilterEngine)?.trimOffscreenMemory(aggressive = aggressive)
    }
}
