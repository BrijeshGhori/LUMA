package com.luma.camera.core.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Centralizes Android runtime permission checks without broad storage permissions.
 *
 * - CAMERA is required for preview, photo capture, and video recording.
 * - RECORD_AUDIO is requested only when the user records video with audio enabled.
 * - WRITE_EXTERNAL_STORAGE is only required on Android 8.0–9.0 (API 26–28) for MediaStore writes.
 */
object PermissionManager {
    const val CAMERA: String = Manifest.permission.CAMERA
    const val RECORD_AUDIO: String = Manifest.permission.RECORD_AUDIO
    const val LEGACY_WRITE_STORAGE: String = Manifest.permission.WRITE_EXTERNAL_STORAGE

    fun requiresLegacyStoragePermission(): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P

    fun hasCameraPermission(context: Context): Boolean =
        isGranted(context, CAMERA)

    fun hasAudioPermission(context: Context): Boolean =
        isGranted(context, RECORD_AUDIO)

    fun hasStorageWritePermission(context: Context): Boolean =
        if (requiresLegacyStoragePermission()) {
            isGranted(context, LEGACY_WRITE_STORAGE)
        } else {
            true
        }

    fun initialCapturePermissions(): Array<String> =
        if (requiresLegacyStoragePermission()) {
            arrayOf(CAMERA, LEGACY_WRITE_STORAGE)
        } else {
            arrayOf(CAMERA)
        }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
