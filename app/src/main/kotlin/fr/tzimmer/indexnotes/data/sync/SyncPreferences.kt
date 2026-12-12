package fr.tzimmer.indexnotes.data.sync

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Ce que la synchronisation retient : activée ou non, le dossier Drive, la dernière réussite. */
@Singleton
class SyncPreferences
  @Inject
  constructor(
    @ApplicationContext context: Context,
  ) {
    private val prefs = context.getSharedPreferences("drive_sync", Context.MODE_PRIVATE)

    var enabled: Boolean
      get() = prefs.getBoolean(KEY_ENABLED, false)
      set(value) = prefs.edit { putBoolean(KEY_ENABLED, value) }

    var rootFolderId: String?
      get() = prefs.getString(KEY_ROOT, null)
      set(value) = prefs.edit { putString(KEY_ROOT, value) }

    var lastSyncAt: Long?
      get() = prefs.getLong(KEY_LAST, 0L).takeIf { it > 0L }
      set(value) = prefs.edit { putLong(KEY_LAST, value ?: 0L) }

    private companion object {
      const val KEY_ENABLED = "enabled"
      const val KEY_ROOT = "root_folder_id"
      const val KEY_LAST = "last_sync_at"
    }
  }
