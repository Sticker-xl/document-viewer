package com.readview.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.readview.app.model.FileCategory
import com.readview.app.model.RecentFile
import com.readview.app.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore(name = "readview_prefs")

class PreferencesRepository(private val context: Context) {

    private val keyThemeMode = stringPreferencesKey("theme_mode")
    private val keyRecentFiles = stringPreferencesKey("recent_files_json")

    val themeModeFlow: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        val raw = prefs[keyThemeMode] ?: ThemeMode.SYSTEM.name
        runCatching { ThemeMode.valueOf(raw) }.getOrDefault(ThemeMode.SYSTEM)
    }

    val recentFilesFlow: Flow<List<RecentFile>> = context.dataStore.data.map { prefs ->
        parseRecents(prefs[keyRecentFiles].orEmpty())
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[keyThemeMode] = mode.name
        }
    }

    suspend fun recordRecentFile(recent: RecentFile) {
        context.dataStore.edit { prefs ->
            val current = parseRecents(prefs[keyRecentFiles].orEmpty()).toMutableList()
            current.removeAll { it.uriString == recent.uriString }
            current.add(0, recent)
            val trimmed = current.take(30)
            prefs[keyRecentFiles] = serializeRecents(trimmed)
        }
    }

    suspend fun removeRecentFile(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = parseRecents(prefs[keyRecentFiles].orEmpty())
                .filterNot { it.uriString == uriString }
            prefs[keyRecentFiles] = serializeRecents(current)
        }
    }

    suspend fun clearAllRecents() {
        context.dataStore.edit { prefs ->
            prefs[keyRecentFiles] = "[]"
        }
    }

    private fun parseRecents(jsonStr: String): List<RecentFile> {
        if (jsonStr.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(jsonStr)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val categoryName = obj.optString("category", FileCategory.UNSUPPORTED.name)
                    val category = runCatching { FileCategory.valueOf(categoryName) }
                        .getOrDefault(FileCategory.UNSUPPORTED)
                    add(
                        RecentFile(
                            uriString = obj.getString("uri"),
                            displayName = obj.getString("name"),
                            mimeType = obj.optString("mime", "*/*"),
                            category = category,
                            lastOpenedEpochMs = obj.optLong("opened", 0L),
                            sizeBytes = obj.optLong("size", -1L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeRecents(list: List<RecentFile>): String {
        val array = JSONArray()
        for (item in list) {
            val obj = JSONObject().apply {
                put("uri", item.uriString)
                put("name", item.displayName)
                put("mime", item.mimeType)
                put("category", item.category.name)
                put("opened", item.lastOpenedEpochMs)
                put("size", item.sizeBytes)
            }
            array.put(obj)
        }
        return array.toString()
    }
}
