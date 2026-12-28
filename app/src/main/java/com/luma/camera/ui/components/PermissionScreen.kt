package com.luma.camera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite

@Composable
fun PermissionScreen(
    isPermanentlyDenied: Boolean,
    needsLegacyStorage: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LumaBlack)
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(LumaSurface)
                    .border(1.dp, LumaOutline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = null,
                    tint = LumaWhite,
                    modifier = Modifier.size(30.dp),
                )
            }

            Text(
                text = "LUMA",
                style = MaterialTheme.typography.headlineSmall,
                color = LumaWhite,
            )

            Text(
                text = when {
                    isPermanentlyDenied ->
                        "Camera access is turned off. Enable it in system settings to capture photos and video."
                    needsLegacyStorage ->
                        "Allow camera and storage access to preview and save photos and video to your device."
                    else ->
                        "Allow camera access to open the live viewfinder. Microphone permission is only requested when recording video with audio."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = LumaGreyPrimary,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = if (isPermanentlyDenied) onOpenSettings else onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = LumaWhite,
                    contentColor = LumaBlack,
                ),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text(
                    text = if (isPermanentlyDenied) "OPEN SETTINGS" else "ENABLE CAMERA",
                    style = MaterialTheme.typography.labelLarge,
                    color = LumaBlack,
                )
            }

            if (isPermanentlyDenied) {
                TextButton(onClick = onRequestPermission) {
                    Text(
                        text = "Try again",
                        style = MaterialTheme.typography.labelMedium,
                        color = LumaGreyPrimary,
                    )
                }
            }
        }
    }
}
