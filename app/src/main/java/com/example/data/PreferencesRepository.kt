package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.docsViewDataStore: DataStore<Preferences> by preferencesDataStore(name = "docs_view_prefs")

enum class SortOption(val label: String) {
  DATE_DESC("Date modified"),
  DATE_ASC("Date modified (oldest)"),
  NAME_ASC("Name (A–Z)"),
  NAME_DESC("Name (Z–A)"),
  SIZE_DESC("File size (largest)"),
  SIZE_ASC("File size (smallest)"),
}

class PreferencesRepository(private val context: Context) {

  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val SORT_OPTION = stringPreferencesKey("sort_option")
    val SAF_TREE_URIS = stringSetPreferencesKey("saf_tree_uris")
  }

  val themeModeFlow: Flow<AppThemeMode> =
    context.docsViewDataStore.data.map { prefs ->
      when (prefs[Keys.THEME_MODE]) {
        AppThemeMode.WHITE.name -> AppThemeMode.WHITE
        else -> AppThemeMode.CLASSIC_BLACK
      }
    }

  val sortOptionFlow: Flow<SortOption> =
    context.docsViewDataStore.data.map { prefs ->
      val saved = prefs[Keys.SORT_OPTION]
      SortOption.entries.firstOrNull { it.name == saved } ?: SortOption.DATE_DESC
    }

  val safTreeUrisFlow: Flow<Set<String>> =
    context.docsViewDataStore.data.map { prefs ->
      prefs[Keys.SAF_TREE_URIS] ?: emptySet()
    }

  suspend fun setThemeMode(mode: AppThemeMode) {
    context.docsViewDataStore.edit { prefs ->
      prefs[Keys.THEME_MODE] = mode.name
    }
  }

  suspend fun setSortOption(option: SortOption) {
    context.docsViewDataStore.edit { prefs ->
      prefs[Keys.SORT_OPTION] = option.name
    }
  }

  suspend fun addSafTreeUri(uriString: String) {
    context.docsViewDataStore.edit { prefs ->
      val current = prefs[Keys.SAF_TREE_URIS] ?: emptySet()
      prefs[Keys.SAF_TREE_URIS] = current + uriString
    }
  }

  suspend fun removeSafTreeUri(uriString: String) {
    context.docsViewDataStore.edit { prefs ->
      val current = prefs[Keys.SAF_TREE_URIS] ?: emptySet()
      prefs[Keys.SAF_TREE_URIS] = current - uriString
    }
  }
}
