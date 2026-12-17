package com.example.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.repository.EqualizerSettings
import com.example.ui.MainViewModel
import com.example.ui.theme.CrimsonPrimary
import com.example.ui.theme.VioletSecondary

val PRESETS = mapOf(
    "Normal" to listOf(0, 0, 0, 0, 0),
    "Bass Boost" to listOf(600, 400, 100, 0, 0),
    "Rock" to listOf(500, 300, -100, 200, 500),
    "Pop" to listOf(-100, 200, 500, 200, -100),
    "Jazz" to listOf(400, 200, 0, 200, 400),
    "Electronic" to listOf(500, 300, 0, 200, 400),
    "Vocal Booster" to listOf(-200, 0, 600, 300, 0),
    "Flat" to listOf(0, 0, 0, 0, 0)
)

val BAND_LABELS = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerDialog(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val eqSettings by viewModel.equalizerSettings.collectAsStateWithLifecycle()

    var isEnabled by remember(eqSettings) { mutableStateOf(eqSettings.isEnabled) }
    var currentPreset by remember(eqSettings) { mutableStateOf(eqSettings.presetName) }
    var bandLevels by remember(eqSettings) { mutableStateOf(eqSettings.bandLevels) }
    var bassBoost by remember(eqSettings) { mutableStateOf(eqSettings.bassBoostStrength) }
    var virtualizer by remember(eqSettings) { mutableStateOf(eqSettings.virtualizerStrength) }

    fun notifyChange(
        newEnabled: Boolean = isEnabled,
        newPreset: String = currentPreset,
        newBands: List<Int> = bandLevels,
        newBass: Int = bassBoost,
        newVirt: Int = virtualizer
    ) {
        val updated = EqualizerSettings(
            isEnabled = newEnabled,
            presetName = newPreset,
            presetIndex = PRESETS.keys.indexOf(newPreset).coerceAtLeast(0),
            bandLevels = newBands,
            bassBoostStrength = newBass,
            virtualizerStrength = newVirt
        )
        viewModel.updateEqualizer(updated)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(24.dp))
                .testTag("equalizer_dialog"),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(VioletSecondary.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = VioletSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Audio Equalizer",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Fine-tune frequencies & bass boost",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = isEnabled,
                            onCheckedChange = {
                                isEnabled = it
                                notifyChange(newEnabled = it)
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = CrimsonPrimary)
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Presets
                Text(
                    text = "EQ Presets",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PRESETS.forEach { (presetName, presetBands) ->
                        val isSelected = currentPreset == presetName
                        FilterChip(
                            selected = isSelected,
                            enabled = isEnabled,
                            onClick = {
                                currentPreset = presetName
                                bandLevels = presetBands
                                notifyChange(newPreset = presetName, newBands = presetBands)
                            },
                            label = { Text(presetName, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VioletSecondary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 5-Band Sliders
                Text(
                    text = "5-Band Graphic Equalizer",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BAND_LABELS.forEachIndexed { index, label ->
                        val currentLevel = bandLevels.getOrElse(index) { 0 }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(62.dp)
                            )
                            Slider(
                                value = currentLevel.toFloat(),
                                onValueChange = { newVal ->
                                    val updatedList = bandLevels.toMutableList()
                                    while (updatedList.size <= index) updatedList.add(0)
                                    updatedList[index] = newVal.toInt()
                                    bandLevels = updatedList
                                    currentPreset = "Custom"
                                    notifyChange(newPreset = "Custom", newBands = updatedList)
                                },
                                valueRange = -1000f..1000f,
                                enabled = isEnabled,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = CrimsonPrimary,
                                    activeTrackColor = CrimsonPrimary
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            val dbVal = (currentLevel / 100.0)
                            Text(
                                text = if (dbVal > 0) "+%.1f dB".format(dbVal) else "%.1f dB".format(dbVal),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(52.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Bass Boost & Virtualizer
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        // Bass Boost
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.VolumeUp,
                                    contentDescription = null,
                                    tint = CrimsonPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Bass Boost",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "${bassBoost / 10}%",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = CrimsonPrimary
                            )
                        }
                        Slider(
                            value = bassBoost.toFloat(),
                            onValueChange = {
                                bassBoost = it.toInt()
                                notifyChange(newBass = it.toInt())
                            },
                            valueRange = 0f..1000f,
                            enabled = isEnabled,
                            colors = SliderDefaults.colors(
                                thumbColor = CrimsonPrimary,
                                activeTrackColor = CrimsonPrimary
                            )
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        // Surround Virtualizer
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.SurroundSound,
                                    contentDescription = null,
                                    tint = VioletSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "3D Surround Virtualizer",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "${virtualizer / 10}%",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = VioletSecondary
                            )
                        }
                        Slider(
                            value = virtualizer.toFloat(),
                            onValueChange = {
                                virtualizer = it.toInt()
                                notifyChange(newVirt = it.toInt())
                            },
                            valueRange = 0f..1000f,
                            enabled = isEnabled,
                            colors = SliderDefaults.colors(
                                thumbColor = VioletSecondary,
                                activeTrackColor = VioletSecondary
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Reset Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            currentPreset = "Normal"
                            bandLevels = listOf(0, 0, 0, 0, 0)
                            bassBoost = 300
                            virtualizer = 200
                            notifyChange(
                                newPreset = "Normal",
                                newBands = listOf(0, 0, 0, 0, 0),
                                newBass = 300,
                                newVirt = 200
                            )
                        }
                    ) {
                        Icon(imageVector = Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reset to Flat")
                    }
                }
            }
        }
    }
}
