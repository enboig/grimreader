package com.schmitzkr.grimreader.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.schmitzkr.grimreader.core.panels.PanelModel
import com.schmitzkr.grimreader.core.panels.customPanelModel
import com.schmitzkr.grimreader.data.Settings
import com.schmitzkr.grimreader.data.panels.ModelDownload
import com.schmitzkr.grimreader.data.panels.PanelModelStore
import com.schmitzkr.grimreader.ui.adaptive.ReadableWidth
import com.schmitzkr.grimreader.ui.components.GrimCard
import com.schmitzkr.grimreader.ui.components.SectionLabel
import com.schmitzkr.grimreader.ui.components.screenTitle
import com.schmitzkr.grimreader.ui.formatBytes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class PanelModelsViewModel @Inject constructor(
    val store: PanelModelStore,
    private val settings: Settings,
) : ViewModel() {
    val outlines = settings.panelOutlines.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val chosen = settings.activePanelModel.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun setOutlines(on: Boolean) = viewModelScope.launch { settings.setPanelOutlines(on) }
}

/**
 * Settings → Comics → Panel detection: the models Panels mode can use, to
 * download, compare and delete. Testing aids live here too: each model's
 * threshold, and outlining what was detected in the reader.
 */
@Composable
fun PanelModelsScreen(onBack: () -> Unit, vm: PanelModelsViewModel = hiltViewModel()) {
    val store = vm.store
    val models by store.models.collectAsStateWithLifecycle()
    val installed by store.installed.collectAsStateWithLifecycle()
    val downloads by store.downloads.collectAsStateWithLifecycle()
    val thresholds by store.thresholds.collectAsStateWithLifecycle()
    val chosen by vm.chosen.collectAsStateWithLifecycle()
    val outlines by vm.outlines.collectAsStateWithLifecycle()
    var confirmDownload by remember { mutableStateOf<PanelModel?>(null) }
    var confirmDelete by remember { mutableStateOf<PanelModel?>(null) }
    var adding by remember { mutableStateOf(false) }

    ReadableWidth {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("Panel detection", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.screenTitle())
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 160.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        "Panels mode zooms from panel to panel with a model that runs on this device. " +
                            "These are experimental: download a few, choose one, and compare them on your comics.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item { SectionLabel("Models", Modifier.padding(0.dp)) }
                items(models, key = { it.id }) { m ->
                    ModelCard(
                        model = m,
                        installed = m.id in installed,
                        chosen = chosen == m.id,
                        download = downloads[m.id],
                        threshold = thresholds[m.id] ?: m.defaultThreshold,
                        onChoose = { store.choose(m.id) },
                        onDownload = { if (store.onMeteredNetwork() || m.downloadBytes == 0L) confirmDownload = m else store.download(m) },
                        onCancel = { store.cancel(m.id) },
                        onDismissError = { store.dismissError(m.id) },
                        onDelete = { confirmDelete = m },
                        onThreshold = { store.setThreshold(m.id, it) },
                    )
                }
                item {
                    OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("Add a model from a URL") }
                }
                item { SectionLabel("Testing", Modifier.padding(0.dp)) }
                item {
                    GrimCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                                Text("Outline detected panels", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Draws each panel found, its reading order, the model and how long it took over the page",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = outlines, onCheckedChange = vm::setOutlines)
                        }
                    }
                }
            }
        }
    }

    confirmDownload?.let { m ->
        val metered = store.onMeteredNetwork()
        AlertDialog(
            onDismissRequest = { confirmDownload = null },
            title = { Text("Download ${m.name}?") },
            text = {
                Text(
                    listOfNotNull(
                        if (m.downloadBytes > 0) "This downloads ${formatBytes(m.downloadBytes)}." else "The size of this download is not known.",
                        if (metered) "You are not on Wi-Fi: this may use your mobile data." else null,
                    ).joinToString(" "),
                )
            },
            confirmButton = { TextButton(onClick = { store.download(m); confirmDownload = null }) { Text("Download") } },
            dismissButton = { TextButton(onClick = { confirmDownload = null }) { Text("Cancel") } },
        )
    }
    confirmDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(if (m.custom) "Remove ${m.name}?" else "Delete ${m.name}?") },
            text = { Text(if (m.custom) "Its file and its entry in this list both go." else "It can be downloaded again later.") },
            confirmButton = {
                TextButton(onClick = {
                    if (m.custom) store.removeCustom(m.id) else store.delete(m.id)
                    confirmDelete = null
                }) { Text(if (m.custom) "Remove" else "Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
    if (adding) AddModelDialog(onDismiss = { adding = false }, onAdd = { store.addCustom(it); adding = false })
}

@Composable
private fun ModelCard(
    model: PanelModel,
    installed: Boolean,
    chosen: Boolean,
    download: ModelDownload?,
    threshold: Float,
    onChoose: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDismissError: () -> Unit,
    onDelete: () -> Unit,
    onThreshold: (Float?) -> Unit,
) {
    GrimCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().then(
                    if (installed) Modifier.selectable(selected = chosen, role = Role.RadioButton, onClick = onChoose) else Modifier,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = chosen && installed, onClick = null, enabled = installed)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(model.name, style = MaterialTheme.typography.titleSmall)
                    val tags = listOfNotNull(
                        if (model.custom) "Unverified" else null,
                        if (model.experimental) "Experimental, for testing" else null,
                        if (installed) "Downloaded" else null,
                    )
                    if (tags.isNotEmpty()) Text(tags.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            Text(model.description, style = MaterialTheme.typography.bodySmall)
            val facts = listOfNotNull(
                model.downloadBytes.takeIf { it > 0 }?.let(::formatBytes),
                model.speed.takeIf { it.isNotBlank() },
                "${model.inputSize} px",
            )
            Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(model.licence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            when {
                download?.error != null -> {
                    Text("Download failed: ${download.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onDismissError(); onDownload() }) { Text("Retry") }
                        TextButton(onClick = onDismissError) { Text("Dismiss") }
                    }
                }
                download != null -> {
                    val total = download.total.takeIf { it > 0 } ?: model.downloadBytes
                    if (total > 0) {
                        LinearProgressIndicator(progress = { (download.done.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Text("${formatBytes(download.done)} of ${formatBytes(total)}", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
                installed -> {
                    Text("Threshold ${"%.2f".format(threshold)}", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = threshold,
                        onValueChange = { onThreshold((it * 20).roundToInt() / 20f) },
                        valueRange = 0.1f..0.9f,
                        steps = 15,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (threshold != model.defaultThreshold) {
                            TextButton(onClick = { onThreshold(null) }) { Text("Default (${"%.2f".format(model.defaultThreshold)})") }
                        }
                        TextButton(onClick = onDelete) { Text(if (model.custom) "Remove" else "Delete") }
                    }
                }
                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onDownload) { Text("Download") }
                    if (model.custom) TextButton(onClick = onDelete) { Text("Remove") }
                }
            }
        }
    }
}

/** A model from a URL: everything the catalog knows about its own models, given by hand. */
@Composable
private fun AddModelDialog(onDismiss: () -> Unit, onAdd: (PanelModel) -> Unit) {
    var url by remember { mutableStateOf("") }
    var size by remember { mutableStateOf("576") }
    var column by remember { mutableStateOf("") }
    var rotate by remember { mutableStateOf(false) }
    var threshold by remember { mutableStateOf("0.4") }
    var sha by remember { mutableStateOf("") }
    val sizeOk = size.toIntOrNull()?.let { it in 64..2048 } == true
    val columnOk = column.isBlank() || column.toIntOrNull()?.let { it in 0..63 } == true
    val thresholdOk = threshold.toFloatOrNull()?.let { it in 0.01f..0.99f } == true
    val shaOk = sha.isBlank() || sha.trim().matches(Regex("[0-9a-fA-F]{64}"))
    val ok = url.trim().startsWith("https://") && sizeOk && columnOk && thresholdOk && shaOk
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a model") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(
                        "An RF-DETR-style ONNX model (an image input and dets/labels outputs), or a zip holding one. " +
                            "Nothing about it is checked: make sure its licence allows your use.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                item { OutlinedTextField(url, { url = it }, label = { Text("URL (https://)") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                item {
                    OutlinedTextField(size, { size = it }, label = { Text("Input size (px)") }, singleLine = true, isError = !sizeOk,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                }
                item {
                    OutlinedTextField(column, { column = it }, label = { Text("Panel column (empty: highest of all)") }, singleLine = true,
                        isError = !columnOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                }
                item {
                    OutlinedTextField(threshold, { threshold = it }, label = { Text("Threshold") }, singleLine = true, isError = !thresholdOk,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                }
                item {
                    OutlinedTextField(sha, { sha = it }, label = { Text("SHA-256 of the .onnx (optional)") }, singleLine = true,
                        isError = !shaOk, modifier = Modifier.fillMaxWidth())
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Turn landscape pages clockwise first", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = rotate, onCheckedChange = { rotate = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                onAdd(
                    customPanelModel(
                        url = url,
                        inputSize = size.toInt(),
                        panelColumn = column.toIntOrNull() ?: PanelModel.MAX_OVER_COLUMNS,
                        rotateLandscape = rotate,
                        threshold = threshold.toFloat(),
                        sha256 = sha.takeIf { it.isNotBlank() },
                    ),
                )
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
