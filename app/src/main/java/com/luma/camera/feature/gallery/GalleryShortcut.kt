package com.luma.camera.feature.gallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite

@Composable
fun GalleryShortcut(
    latestMedia: MediaItem?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(LumaSurface)
            .border(1.dp, LumaOutline, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (latestMedia != null) {
            AsyncImage(
                model = Uri.parse(latestMedia.uriString),
                contentDescription = "Open latest captured media",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (latestMedia.type == MediaType.VIDEO) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LumaSurface.copy(alpha = 0.78f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = LumaWhite,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        } else {
            Icon(
                imageVector = Icons.Rounded.PhotoLibrary,
                contentDescription = "Open gallery",
                tint = LumaWhite.copy(alpha = if (enabled) 0.9f else 0.35f),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

fun openMediaInSystemViewer(context: Context, latestMedia: MediaItem?): Boolean {
    val viewIntent = if (latestMedia != null) {
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(latestMedia.uriString), latestMedia.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_APP_GALLERY)
        }
    }
    return runCatching {
        context.startActivity(viewIntent)
        true
    }.getOrElse {
        val fallback = Intent(Intent.ACTION_VIEW).apply {
            type = "image/*"
        }
        runCatching {
            context.startActivity(fallback)
            true
        }.getOrDefault(false)
    }
}
