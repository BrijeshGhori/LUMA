package com.luma.camera.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.HistoryEntry
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaCharcoal
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun DraftRecoveryBanner(
    draftTimestampMs: Long?,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val timeLabel = remember(draftTimestampMs) {
        draftTimestampMs?.let {
            SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(it))
        } ?: "earlier"
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(LumaCharcoal)
            .border(1.dp, LumaAccent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Resume unsaved draft?",
                style = MaterialTheme.typography.labelMedium,
                color = LumaWhite,
            )
            Text(
                text = "Saved $timeLabel",
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreySecondary,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "DISCARD",
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreyPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onDiscard)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(LumaAccent)
                    .clickable(onClick = onResume)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "RESUME",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaBlack,
                )
            }
        }
    }
}

@Composable
internal fun HistorySheetDialog(
    entries: List<HistoryEntry>,
    activeIndex: Int,
    onJumpTo: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(LumaCharcoal)
                .border(1.dp, LumaOutline, RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Edit History",
                    style = MaterialTheme.typography.titleMedium,
                    color = LumaWhite,
                )
                Text(
                    text = "CLOSE",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreyPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (entries.isEmpty()) {
                Text(
                    text = "No edits recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LumaGreySecondary,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(entries, key = { _, e -> e.id }) { idx, entry ->
                        val isActive = idx == activeIndex
                        val isFuture = idx > activeIndex
                        val timeText = remember(entry.timestampMs) {
                            SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(entry.timestampMs))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive) LumaAccentSoft else LumaSurface)
                                .border(
                                    width = 1.dp,
                                    color = if (isActive) LumaAccent else LumaOutline,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    onJumpTo(idx)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = when {
                                    isActive -> LumaAccent
                                    isFuture -> LumaGreySecondary
                                    else -> LumaWhite
                                },
                            )
                            Text(
                                text = timeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = LumaGreySecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SaveUserLookDialog(
    onSave: (name: String, description: String, tags: String, family: FilterFamily) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var selectedFamily by remember { mutableStateOf(FilterFamily.DAYLIGHT_NEGATIVE) }
    val families = remember { FilterFamily.entries.filter { it != FilterFamily.CUSTOM_LUT } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(LumaCharcoal)
                .border(1.dp, LumaOutline, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Save Look to Film Lab",
                style = MaterialTheme.typography.titleMedium,
                color = LumaWhite,
            )
            Text(
                text = "Reusable across Live Camera, Photo Studio, and Video Studio.",
                style = MaterialTheme.typography.bodySmall,
                color = LumaGreySecondary,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(32) },
                singleLine = true,
                label = { Text("Look name", style = MaterialTheme.typography.labelSmall) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LumaAccent,
                    unfocusedBorderColor = LumaOutline,
                    focusedTextColor = LumaWhite,
                    unfocusedTextColor = LumaWhite,
                    focusedLabelColor = LumaAccent,
                    unfocusedLabelColor = LumaGreySecondary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it.take(80) },
                singleLine = true,
                label = { Text("Notes (optional)", style = MaterialTheme.typography.labelSmall) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LumaAccent,
                    unfocusedBorderColor = LumaOutline,
                    focusedTextColor = LumaWhite,
                    unfocusedTextColor = LumaWhite,
                    focusedLabelColor = LumaAccent,
                    unfocusedLabelColor = LumaGreySecondary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it.take(64) },
                singleLine = true,
                label = { Text("Tags (comma separated)", style = MaterialTheme.typography.labelSmall) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LumaAccent,
                    unfocusedBorderColor = LumaOutline,
                    focusedTextColor = LumaWhite,
                    unfocusedTextColor = LumaWhite,
                    focusedLabelColor = LumaAccent,
                    unfocusedLabelColor = LumaGreySecondary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            LazyRow(
                contentPadding = PaddingValues(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(families) { family ->
                    val selected = family == selectedFamily
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) LumaAccentSoft else LumaSurface)
                            .border(1.dp, if (selected) LumaAccent else LumaOutline, RoundedCornerShape(12.dp))
                            .clickable { selectedFamily = family }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = family.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) LumaAccent else LumaWhite,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "CANCEL",
                    style = MaterialTheme.typography.labelLarge,
                    color = LumaGreyPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(LumaAccent)
                        .clickable { onSave(name, description, tags, selectedFamily) }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = "SAVE LOOK",
                        style = MaterialTheme.typography.labelLarge,
                        color = LumaBlack,
                    )
                }
            }
        }
    }
}
