package com.schmitzkr.grimreader.data.panels

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import com.schmitzkr.grimreader.core.panels.PanelCatalog
import com.schmitzkr.grimreader.core.panels.PanelModel
import com.schmitzkr.grimreader.core.panels.downloadPanelModel
import com.schmitzkr.grimreader.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A model download under way, or the error that ended the last one. */
data class ModelDownload(val done: Long = 0, val total: Long = 0, val error: String? = null) {
    val running: Boolean get() = error == null
}

/**
 * The panel-detection models on this device: which are offered (the
 * catalog plus any added from a URL), which are downloaded, downloads under
 * way, and which one Panels mode uses. Models live in
 * `filesDir/panel-models/<id>.onnx`, not in the cache, so the system never
 * clears them behind the reader's back.
 *
 * Models come from public hosts, so they are fetched with a client of
 * their own that never carries the server's credentials.
 */
@Singleton
class PanelModelStore @Inject constructor(
    private val context: Context,
    private val settings: Settings,
    private val detector: PanelDetector,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val dir: File get() = File(context.filesDir, "panel-models")

    val models: StateFlow<List<PanelModel>> = settings.customPanelModels
        .map { PanelCatalog.models + it }
        .stateIn(scope, SharingStarted.Eagerly, PanelCatalog.models)

    private val _installed = MutableStateFlow(scanInstalled())
    /** Ids of the models downloaded and in place. */
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, ModelDownload>>(emptyMap())
    val downloads: StateFlow<Map<String, ModelDownload>> = _downloads.asStateFlow()
    private val jobs = HashMap<String, Job>()

    /** The model Panels mode runs: the chosen one while it is downloaded, else none. */
    val active: StateFlow<PanelModel?> = combine(settings.activePanelModel, models, installed) { id, all, have ->
        all.firstOrNull { it.id == id && it.id in have }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Each model's threshold: the user's, or the model's default. */
    val thresholds: StateFlow<Map<String, Float>> = combine(settings.panelThresholds, models) { set, all ->
        all.associate { it.id to (set[it.id] ?: it.defaultThreshold) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    fun fileFor(id: String): File = File(dir, "$id.onnx")

    private fun scanInstalled(): Set<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".onnx") }?.map { it.name.removeSuffix(".onnx") }?.toSet() ?: emptySet()

    /** Whether the current network may cost the user money, so a large download is worth a warning. */
    fun onMeteredNetwork(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false

    fun download(model: PanelModel) {
        synchronized(jobs) {
            if (jobs[model.id]?.isActive == true) return
            _downloads.update { it + (model.id to ModelDownload()) }
            jobs[model.id] = scope.launch {
                try {
                    downloadPanelModel(client, model, fileFor(model.id)) { done, total ->
                        _downloads.update { it + (model.id to ModelDownload(done, total)) }
                    }
                    _installed.value = scanInstalled()
                    _downloads.update { it - model.id }
                    // The first model downloaded is the one used, until another is chosen.
                    if (settings.activePanelModel.first() == null) settings.setActivePanelModel(model.id)
                } catch (e: CancellationException) {
                    _downloads.update { it - model.id }
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Model ${model.id} failed to download", e)
                    _downloads.update { it + (model.id to ModelDownload(error = e.message ?: "The download failed")) }
                } finally {
                    synchronized(jobs) { if (jobs[model.id] === coroutineContext[Job]) jobs.remove(model.id) }
                }
            }
        }
    }

    fun cancel(id: String) {
        synchronized(jobs) { jobs.remove(id) }?.cancel()
        _downloads.update { it - id }
    }

    /** Clears a failed download's message. */
    fun dismissError(id: String) = _downloads.update { m -> if (m[id]?.error != null) m - id else m }

    fun delete(id: String) = scope.launch {
        cancel(id)
        detector.release(id)
        fileFor(id).delete()
        _installed.value = scanInstalled()
        if (settings.activePanelModel.first() == id) settings.setActivePanelModel(null)
    }

    fun choose(id: String) = scope.launch { settings.setActivePanelModel(id) }

    fun setThreshold(id: String, threshold: Float?) = scope.launch { settings.setPanelThreshold(id, threshold) }

    fun addCustom(model: PanelModel) = scope.launch {
        val custom = settings.customPanelModels.first().filterNot { it.id == model.id }
        settings.setCustomPanelModels(custom + model)
    }

    /** Forgets a model added from a URL, and its file. */
    fun removeCustom(id: String) = scope.launch {
        delete(id).join()
        settings.setCustomPanelModels(settings.customPanelModels.first().filterNot { it.id == id })
    }

    private companion object {
        const val TAG = "PanelModels"
    }
}
