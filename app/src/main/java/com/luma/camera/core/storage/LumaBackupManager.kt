package com.luma.camera.core.storage

import android.content.Context
import android.net.Uri
import com.luma.camera.data.datastore.EditingJsonCodec
import com.luma.camera.domain.model.LumaBackupBundle
import com.luma.camera.domain.repository.EditProjectRepository
import com.luma.camera.domain.repository.UserLookRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BackupSummary(
    val userLooksCount: Int,
    val editProjectsCount: Int,
)

/**
 * Portable JSON backup & restore for user-saved Film Lab looks and non-destructive edit projects.
 * Uses Android SAF document URIs — zero broad storage permissions required.
 */
class LumaBackupManager(
    context: Context,
    private val userLookRepository: UserLookRepository,
    private val editProjectRepository: EditProjectRepository,
) {
    private val contentResolver = context.applicationContext.contentResolver

    suspend fun exportToUri(uri: Uri): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val looks = userLookRepository.getAll()
            val projects = editProjectRepository.getAll()
            val json = EditingJsonCodec.encodeBackupBundle(
                LumaBackupBundle(
                    userLooks = looks,
                    editProjects = projects,
                ),
            )
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Unable to open backup destination.")
            BackupSummary(userLooksCount = looks.size, editProjectsCount = projects.size)
        }
    }

    suspend fun importFromUri(uri: Uri): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            } ?: error("Unable to read backup file.")
            val bundle = EditingJsonCodec.decodeBackupBundle(raw).getOrThrow()
            bundle.userLooks.forEach { look -> userLookRepository.save(look) }
            bundle.editProjects.forEach { project -> editProjectRepository.saveProject(project) }
            BackupSummary(
                userLooksCount = bundle.userLooks.size,
                editProjectsCount = bundle.editProjects.size,
            )
        }
    }
}
