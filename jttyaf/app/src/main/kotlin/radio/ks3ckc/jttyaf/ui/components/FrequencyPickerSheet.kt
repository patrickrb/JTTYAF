package radio.ks3ckc.jttyaf.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.MainViewModel
import com.k1af.ft8af.R
import com.k1af.ft8af.database.ControlMode
import com.k1af.ft8af.database.OperationBand
import com.k1af.ft8af.rigs.BaseRigOperation
import radio.ks3ckc.jttyaf.theme.*

/**
 * Applies a band selection (by index into [OperationBand.bandList]) to the app: updates
 * GeneralVariables, persists the new bandFreq in config, refreshes QSL callsigns, and
 * pushes the new frequency to the rig when CAT/RTS/DTR control is active.
 *
 * Shared between the Settings band picker and the TxStrip frequency picker.
 */
fun selectBandIndex(mainViewModel: MainViewModel, context: Context, index: Int) {
    // Compare the meter (wavelength) band, not the index — see shouldClearOnBandChange.
    val oldWaveLength = BaseRigOperation.getMeterFromFreq(GeneralVariables.band)
    GeneralVariables.bandListIndex = index
    GeneralVariables.band = OperationBand.getBandFreq(index)
    // An explicit operator choice: this is the dial the app asserts from now on, and the
    // one the reassert heartbeat re-sends — protected from being overwritten by rig
    // echoes until the rig confirms it. See RigDialTarget.
    GeneralVariables.operatorChoseDial(GeneralVariables.band)
    val newWaveLength = BaseRigOperation.getMeterFromFreq(GeneralVariables.band)
    mainViewModel.databaseOpr.writeConfig(
        "bandFreq", GeneralVariables.band.toString(), null,
    )
    mainViewModel.databaseOpr.getAllQSLCallsigns()
    // Notify observers (TxStrip pill, Settings band picker) so the UI updates
    // without waiting for a rig onFreqChanged round-trip.
    GeneralVariables.mutableBandChange.postValue(index)
    // The operator picked a new band — optionally clear the stale receive text so the
    // operate screen reflects the new band (tester request).
    if (MainViewModel.shouldClearOnBandChange(
            GeneralVariables.clearOnBandModeChange, oldWaveLength, newWaveLength,
        )
    ) {
        mainViewModel.clearDecodes()
    }

    // Per-band output level (issue #355): when enabled and this band has a
    // saved level that differs from the current one, restore it and tell the
    // operator where the change came from. Bands with no saved value keep the
    // current (global) level.
    val restoredLevel = radio.ks3ckc.jttyaf.restoredOutputLevelForBand(newWaveLength)
    if (restoredLevel != null) {
        GeneralVariables.volumePercent = restoredLevel / 100f
        GeneralVariables.mutableVolumePercent.postValue(restoredLevel / 100f)
        mainViewModel.databaseOpr.writeConfig("volumeValue", restoredLevel.toString(), null)
        mainViewModel.baseRig?.connector?.setRFVolume(restoredLevel)
        android.widget.Toast.makeText(
            context,
            context.getString(R.string.per_band_volume_restored, restoredLevel, newWaveLength),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    val cm = GeneralVariables.controlMode
    val connected = mainViewModel.isRigConnected()
    android.util.Log.d(
        "FrequencyPicker",
        "bandSelect: index=$index, band=${GeneralVariables.band}, " +
            "controlMode=$cm, rigConnected=$connected",
    )
    try {
        val dir = context.getExternalFilesDir(null)
        if (dir != null) {
            val ts = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
                .format(java.util.Date())
            java.io.File(dir, "debug.log").appendText(
                "$ts bandSelect: index=$index, band=${GeneralVariables.band}, " +
                    "controlMode=$cm, rigConnected=$connected\n",
            )
        }
    } catch (_: Exception) {
    }

    if (cm == ControlMode.CAT || cm == ControlMode.RTS || cm == ControlMode.DTR) {
        mainViewModel.setOperationBand()
    }
}

/**
 * Resolve [GeneralVariables.bandListIndex] from the dial in use and tell the observers.
 *
 * Needed whenever the index and the dial can have drifted apart without a selection:
 *  - after [OperationBand.bandList] is rebuilt. Adding or removing a custom dial reloads
 *    the list from bands.txt, which drops the entries [OperationBand.getIndexByFreq] had
 *    appended for rig-reported dials and shifts everything after them, so the old index
 *    can point at a different dial or past the end;
 *  - once the saved settings have loaded. The UI is composed before they arrive, and
 *    loading them sets the dial without announcing it (a fresh install has no saved dial
 *    at all), so the pickers would highlight no band until the first selection.
 *
 * [announce] is how observers are told; it is a parameter only so a test can see the
 * announcement without depending on LiveData's main-thread hand-off.
 */
internal fun resyncBandIndex(
    announce: (Int) -> Unit = { GeneralVariables.mutableBandChange.postValue(it) },
) {
    GeneralVariables.bandListIndex = OperationBand.getIndexByFreq(GeneralVariables.band)
    announce(GeneralVariables.bandListIndex)
}

/**
 * Save an operator-defined dial and tune to it. Returns null on success, or the
 * message to show when the input is rejected (nothing is saved or retuned then).
 */
fun addCustomDial(
    mainViewModel: MainViewModel,
    context: Context,
    freqInput: String,
    label: String,
): String? {
    val operationBand = mainViewModel.operationBand ?: OperationBand.getInstance(context)
    val error = operationBand.addCustomBand(freqInput, label, 0)
    if (error != null) return error
    selectBandIndex(
        mainViewModel, context,
        OperationBand.getIndexByFreq(OperationBand.parseCustomFreq(freqInput)),
    )
    return null
}

/**
 * Forget an operator-defined dial. The radio is not retuned: if the removed dial is the
 * one in use it simply stops being a saved frequency.
 */
fun removeCustomDial(mainViewModel: MainViewModel, context: Context, dial: OperationBand.Band) {
    val operationBand = mainViewModel.operationBand ?: OperationBand.getInstance(context)
    operationBand.removeCustomBand(dial.band, dial.mode)
    resyncBandIndex()
}

/**
 * What a typed custom dial means, e.g. "14.095000 MHz · 20m", or null while the input
 * is not an acceptable frequency. The entry is in Hz, where a slipped digit is a factor
 * of ten; echoing the value back in MHz with its band makes that visible before saving.
 */
internal fun customDialPreview(freqInput: String): String? {
    val hz = OperationBand.parseCustomFreq(freqInput)
    if (!OperationBand.isValidCustomFreq(hz)) return null
    return BaseRigOperation.getFrequencyFloat(hz) + " MHz · " + BaseRigOperation.getMeterFromFreq(hz)
}

/** The operator-defined dials in [bands], in list order. */
internal fun customDials(bands: List<OperationBand.Band>): List<OperationBand.Band> =
    bands.filter { it.custom }

internal data class BandGroup(
    val waveLength: String,
    val primaryIndex: Int,
    val primaryFreqHz: Long,
    val alternates: List<Pair<Int, Long>>,
)

/**
 * Build the band model from the band list:
 *   - Group entries by waveLength (file order preserved), skipping hidden bands.
 *   - Primary = first entry with marked == true; fall back to first entry in group.
 *   - Alternates = every other entry in the group, in file order.
 *
 * The JTTY plan has one dial per band, so a band's alternates are whatever the operator
 * added (custom dials) plus any off-plan dial a CAT rig reported.
 */
internal fun buildBandGroups(
    bands: List<OperationBand.Band>,
    isExcluded: (String) -> Boolean,
): List<BandGroup> {
    val order = LinkedHashMap<String, MutableList<Pair<Int, OperationBand.Band>>>()
    for (i in bands.indices) {
        val b = bands[i]
        if (isExcluded(b.waveLength)) continue
        order.getOrPut(b.waveLength) { mutableListOf() }.add(i to b)
    }
    return order.map { (wave, entries) ->
        val primary = entries.firstOrNull { it.second.marked } ?: entries.first()
        val alternates = entries.filter { it.first != primary.first }
            .map { it.first to it.second.band }
        BandGroup(
            waveLength = wave,
            primaryIndex = primary.first,
            primaryFreqHz = primary.second.band,
            alternates = alternates,
        )
    }
}

/** Whether any band has an alternate dial; without one the alternates toggle is a dead control. */
internal fun hasAlternates(groups: List<BandGroup>): Boolean = groups.any { it.alternates.isNotEmpty() }

internal fun formatMhz(freqHz: Long): String {
    val mhz = freqHz / 1_000_000.0
    return String.format(java.util.Locale.US, "%.3f", mhz)
}

@Composable
fun FrequencyPickerSheet(
    visible: Boolean,
    currentBandIndex: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    onAddCustom: (freqInput: String, label: String) -> String?,
    onRemoveCustom: (OperationBand.Band) -> Unit,
) {
    JttyAfBottomSheet(visible = visible, onDismiss = onDismiss) {
        // Bumped whenever a custom dial is added or removed, so the tiles and the
        // dialog's list are rebuilt from the reloaded band list.
        var bandListRevision by remember { mutableIntStateOf(0) }
        val groups = remember(GeneralVariables.excludedBands.toSet(), bandListRevision) {
            buildBandGroups(OperationBand.bandList.toList(), GeneralVariables::isBandExcluded)
        }
        var showAlternates by remember { mutableStateOf(false) }
        var showCustomDial by remember { mutableStateOf(false) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.freq_select_title),
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = GeistMonoFamily,
                letterSpacing = 0.06.sp,
                modifier = Modifier.padding(bottom = 12.dp),
            )

            BandTileGrid(
                groups = groups,
                currentBandIndex = currentBandIndex,
                onTileClick = onSelect,
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Show / hide alternates toggle. The JTTY plan is one dial per band, so
            // there is nothing to expand until the operator adds a dial of their own
            // or a CAT rig reports one that is off the plan.
            if (hasAlternates(groups)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showAlternates = !showAlternates }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (showAlternates) stringResource(R.string.freq_hide_alternates) else stringResource(R.string.freq_show_alternates),
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = GeistMonoFamily,
                        letterSpacing = 0.08.sp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (showAlternates) "△" else "▽",
                        color = TextFaint,
                        fontSize = 11.sp,
                    )
                }

                if (showAlternates) {
                    Spacer(modifier = Modifier.height(4.dp))
                    AlternatesList(
                        groups = groups,
                        currentBandIndex = currentBandIndex,
                        onChipClick = onSelect,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            // Add / remove the operator's own dials.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showCustomDial = true }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.freq_custom),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistMonoFamily,
                    letterSpacing = 0.08.sp,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "+", color = TextFaint, fontSize = 13.sp)
            }
        }

        if (showCustomDial) {
            CustomDialDialog(
                dials = remember(bandListRevision) { customDials(OperationBand.bandList.toList()) },
                onDismiss = { showCustomDial = false },
                onAdd = { freqInput, label ->
                    val error = onAddCustom(freqInput, label)
                    if (error == null) {
                        bandListRevision++
                        showCustomDial = false
                    }
                    error
                },
                onRemove = { dial ->
                    onRemoveCustom(dial)
                    bandListRevision++
                },
            )
        }
    }
}

/**
 * Add an operator-defined dial (frequency in Hz plus an optional label) and list the
 * ones already saved so they can be removed. [onAdd] returns null on success or the
 * message to show; a rejected entry keeps the dialog open with the text intact.
 */
@Composable
private fun CustomDialDialog(
    dials: List<OperationBand.Band>,
    onDismiss: () -> Unit,
    onAdd: (freqInput: String, label: String) -> String?,
    onRemove: (OperationBand.Band) -> Unit,
) {
    var freqInput by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
        cursorColor = Accent,
        focusedBorderColor = Accent,
        unfocusedBorderColor = BorderStrong,
        focusedLabelColor = Accent,
        unfocusedLabelColor = TextMuted,
    )

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(BgSurface2)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.customFreqTitle),
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
            )

            OutlinedTextField(
                value = freqInput,
                onValueChange = { typed ->
                    // Whole Hz only, capped at the longest frequency the app accepts.
                    if (typed.length <= 11 && typed.all { it.isDigit() }) {
                        freqInput = typed
                        error = null
                    }
                },
                label = { Text(stringResource(R.string.customFreqHzHint)) },
                supportingText = {
                    // Echo the entry back in MHz with its band: a slipped digit shows.
                    val shown = error ?: customDialPreview(freqInput)
                    if (shown != null) {
                        Text(shown, color = if (error != null) StatusWarn else TextMuted)
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = fieldColors,
                textStyle = TextStyle(
                    fontFamily = GeistMonoFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = label,
                onValueChange = { label = it.take(16) },
                label = { Text(stringResource(R.string.customFreqLabelHint)) },
                singleLine = true,
                colors = fieldColors,
                textStyle = TextStyle(fontFamily = GeistMonoFamily, fontSize = 15.sp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel), color = TextMuted)
                }
                TextButton(onClick = { error = onAdd(freqInput, label) }) {
                    Text(stringResource(R.string.action_save), color = Accent, fontWeight = FontWeight.SemiBold)
                }
            }

            // Saved dials, each removable.
            for (dial in dials) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = formatMhz(dial.band) + " MHz",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistMonoFamily,
                        )
                        Text(text = dial.waveLength, color = TextMuted, fontSize = 12.sp)
                    }
                    TextButton(onClick = { onRemove(dial) }) {
                        Text(stringResource(R.string.delete), color = StatusWarn)
                    }
                }
            }
        }
    }
}

@Composable
private fun BandTileGrid(
    groups: List<BandGroup>,
    currentBandIndex: Int,
    onTileClick: (Int) -> Unit,
) {
    val columns = 3
    val rows = groups.chunked(columns)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (g in row) {
                    // If an alternate within this group is the active selection,
                    // surface that on the tile so the user doesn't have to open the
                    // alternates list to see what's tuned. Tapping the tile still
                    // tunes to the band's primary — that's also the "reset to
                    // default" gesture for getting off an alternate.
                    val selectedAlt = g.alternates.firstOrNull { it.first == currentBandIndex }
                    val isSelected = g.primaryIndex == currentBandIndex || selectedAlt != null
                    val displayFreqHz = selectedAlt?.second ?: g.primaryFreqHz
                    BandTile(
                        waveLength = g.waveLength,
                        freqHz = displayFreqHz,
                        isSelected = isSelected,
                        isAlternate = selectedAlt != null,
                        modifier = Modifier.weight(1f),
                        onClick = { onTileClick(g.primaryIndex) },
                    )
                }
                // Pad incomplete row with empty weights so tiles stay sized consistently.
                repeat(columns - row.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BandTile(
    waveLength: String,
    freqHz: Long,
    isSelected: Boolean,
    isAlternate: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = if (isSelected) AccentSoft else BgSurface3
    val bandColor = if (isSelected) Accent else TextPrimary
    val freqColor = if (isSelected) Accent else TextMuted

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable { onClick() }
            .padding(vertical = 12.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = waveLength,
                color = bandColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GeistMonoFamily,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isAlternate) {
                    Text(
                        text = stringResource(R.string.freq_alt_prefix),
                        color = freqColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = GeistMonoFamily,
                        letterSpacing = 0.08.sp,
                    )
                }
                Text(
                    text = formatMhz(freqHz),
                    color = freqColor,
                    fontSize = 11.sp,
                    fontFamily = GeistMonoFamily,
                )
            }
        }
    }
}

@Composable
private fun AlternatesList(
    groups: List<BandGroup>,
    currentBandIndex: Int,
    onChipClick: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (g in groups) {
            if (g.alternates.isEmpty()) continue
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = g.waveLength,
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistMonoFamily,
                    modifier = Modifier.width(44.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (alt in g.alternates) {
                        AlternateChip(
                            label = formatMhz(alt.second),
                            isSelected = alt.first == currentBandIndex,
                            onClick = { onChipClick(alt.first) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlternateChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (isSelected) AccentSoft else BgSurface3
    val fg = if (isSelected) Accent else TextMuted
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistMonoFamily,
        )
    }
}
