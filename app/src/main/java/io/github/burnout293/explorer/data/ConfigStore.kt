package io.github.burnout293.explorer.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

val ConfigJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/** The whole configuration, in one JSON file. */
class ConfigStore(context: Context, scope: CoroutineScope) {
    private val file = AtomicFile(File(context.filesDir, "explorer.json"))
    private val _config = MutableStateFlow(load())
    val config: StateFlow<Config> = _config.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            _config.drop(1).collectLatest { latest ->
                delay(250)
                withContext(NonCancellable) { save(latest) }
            }
        }
    }

    fun edit(change: (Config) -> Config) = _config.update(change)

    private fun load(): Config = try {
        if (file.baseFile.exists()) ConfigJson.decodeFromString(file.readFully().decodeToString()) else Config()
    } catch (e: Exception) {
        Log.w(TAG, "Unreadable configuration, starting afresh", e)
        file.baseFile.copyTo(File(file.baseFile.path + ".unreadable"), overwrite = true)
        Config()
    }

    private fun save(config: Config) {
        val stream = file.startWrite()
        try {
            stream.write(ConfigJson.encodeToString(Config.serializer(), config).encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            Log.e(TAG, "Configuration not saved", e)
            file.failWrite(stream)
        }
    }

    private companion object {
        const val TAG = "ConfigStore"
    }
}
