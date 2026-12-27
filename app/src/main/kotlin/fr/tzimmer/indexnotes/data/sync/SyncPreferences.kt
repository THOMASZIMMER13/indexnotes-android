package fr.tzimmer.indexnotes.data.sync

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.domain.PendingPurge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** A shared folder: its Drive file, and whether this account created it. */
data class Share(
  val folderId: String,
  val fileId: String,
  val owner: Boolean,
  // this account can only read it ("lecture seule")
  val readOnly: Boolean = false,
  // its content is encrypted with a key of the folder
  val sealed: Boolean = false,
)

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

    /** Where the notes are synced; Google Drive for those who connected before there was a choice. */
    var provider: SyncProvider
      get() = SyncProvider.entries.firstOrNull { it.name == prefs.getString(KEY_PROVIDER, null) } ?: SyncProvider.GOOGLE_DRIVE
      set(value) = prefs.edit { putString(KEY_PROVIDER, value.name) }

    var rootFolderId: String?
      get() = prefs.getString(KEY_ROOT, null)
      set(value) = prefs.edit { putString(KEY_ROOT, value) }

    var lastSyncAt: Long?
      get() = prefs.getLong(KEY_LAST, 0L).takeIf { it > 0L }
      set(value) = prefs.edit { putLong(KEY_LAST, value ?: 0L) }

    /**
     * Les éléments supprimés définitivement du téléphone, dont le fichier reste à effacer de Drive
     * (« note:<id> » ou « folder:<id> »), avec la version connue à ce moment (« @ » : celle de
     * Drive ; « < » : celle du téléphone) : sans cela, la synchronisation les ferait revenir.
     */
    val pendingPurges: Map<String, PendingPurge>
      get() =
        prefs.getStringSet(KEY_PENDING_DELETES, emptySet()).orEmpty().associate { line ->
          line.substringBefore('@').substringBefore('<') to
            PendingPurge(line.substringAfter('@', "").toLongOrNull(), line.substringAfter('<', "").toLongOrNull())
        }

    val pendingRemoteDeletes: Set<String> get() = pendingPurges.keys

    @Synchronized
    fun addPendingRemoteDelete(
      key: String,
      purge: PendingPurge,
    ) = savePurges(pendingPurges + (key to purge))

    /** Drive knows: these deletions no longer wait. */
    @Synchronized
    fun removePendingPurges(done: Set<String>) = savePurges(pendingPurges - done)

    private fun savePurges(purges: Map<String, PendingPurge>) {
      val lines =
        purges.map { (key, purge) ->
          when {
            purge.base != null -> "$key@${purge.base}"
            purge.upTo != null -> "$key<${purge.upTo}"
            else -> key
          }
        }
      prefs.edit { putStringSet(KEY_PENDING_DELETES, lines.toSet()) }
    }

    /** The Google account of the last sync, to notice when another one is connected. */
    var syncedAccount: String?
      get() = prefs.getString(KEY_ACCOUNT, null)
      set(value) = prefs.edit { putString(KEY_ACCOUNT, value) }

    /** Just (re)connected: the next sync looks at which account it is. */
    var accountToCheck: Boolean
      get() = prefs.getBoolean(KEY_CHECK_ACCOUNT, false)
      set(value) = prefs.edit { putBoolean(KEY_CHECK_ACCOUNT, value) }

    /** Where the list of Drive changes was read up to; null: next sync reads everything. */
    var changesToken: String?
      get() = prefs.getString(KEY_CHANGES, null)
      set(value) = prefs.edit { putString(KEY_CHANGES, value) }

    /** Files are written in format 2 (locked notes sealed whole, title included). */
    var writeFormat2: Boolean
      get() = prefs.getBoolean(KEY_FORMAT_2, false)
      set(value) =
        prefs.edit {
          putBoolean(KEY_FORMAT_2, value)
          putBoolean(KEY_FORMAT_2_CHOSEN, true)
        }

    /** The switch was used on this device: its choice is respected. */
    val format2Chosen: Boolean get() = prefs.getBoolean(KEY_FORMAT_2_CHOSEN, false)

    /** Another device of the account seals the titles of locked notes: this one follows. */
    fun adoptFormat2() = prefs.edit { putBoolean(KEY_FORMAT_2, true) }

    /** Where Drive receives a big file being sent ([key]), to go on after a lost network. */
    fun uploadAddress(key: String): String? = prefs.getString(KEY_UPLOAD + key, null)

    fun setUploadAddress(
      key: String,
      address: String?,
    ) = prefs.edit { if (address == null) remove(KEY_UPLOAD + key) else putString(KEY_UPLOAD + key, address) }

    /** A note is on its way out of a shared folder: the next sync reads everything. */
    var sharedPending: Boolean
      get() = prefs.getBoolean(KEY_SHARED_PENDING, false)
      set(value) = prefs.edit { putBoolean(KEY_SHARED_PENDING, value) }

    /** The address of the Google account, written in encrypted shared folders. */
    var accountEmail: String?
      get() = prefs.getString(KEY_EMAIL, null)
      set(value) = prefs.edit { putString(KEY_EMAIL, value) }

    /** The background sync every 15 minutes (on by default). */
    var backgroundEnabled: Boolean
      get() = prefs.getBoolean(KEY_BACKGROUND, true)
      set(value) = prefs.edit { putBoolean(KEY_BACKGROUND, value) }

    /** Why the last background sync failed, said once when the app opens; null if it worked. */
    var backgroundError: String?
      get() = prefs.getString(KEY_BACKGROUND_ERROR, null)
      set(value) = prefs.edit { putString(KEY_BACKGROUND_ERROR, value) }

    /** The shared folders of this phone. */
    val shares: List<Share>
      get() =
        prefs.getStringSet(KEY_SHARES, emptySet()).orEmpty().mapNotNull { line ->
          val parts = line.split('|')
          if (parts.size >=
            3
          ) {
            Share(parts[0], parts[1], parts[2] == "owner", parts.getOrNull(3) == "ro", parts.getOrNull(4) == "sealed")
          } else {
            null
          }
        }

    private val _sharesFlow = MutableStateFlow(shares)
    val sharesFlow: StateFlow<List<Share>> = _sharesFlow.asStateFlow()

    fun putShare(share: Share) = saveShares(shares.filterNot { it.fileId == share.fileId } + share)

    fun removeShare(share: Share) {
      saveShares(shares.filterNot { it.fileId == share.fileId })
      prefs.edit { remove(KEY_KNOWN + share.fileId) }
    }

    fun knownItems(fileId: String): Set<String> = prefs.getStringSet(KEY_KNOWN + fileId, emptySet()).orEmpty().toSet()

    fun setKnownItems(
      fileId: String,
      keys: Set<String>,
    ) = prefs.edit { putStringSet(KEY_KNOWN + fileId, keys) }

    private fun saveShares(list: List<Share>) {
      val lines =
        list
          .map {
            "${it.folderId}|${it.fileId}|${if (it.owner) "owner" else "guest"}|${if (it.readOnly) "ro" else "rw"}|${if (it.sealed) "sealed" else "plain"}"
          }.toSet()
      prefs.edit { putStringSet(KEY_SHARES, lines) }
      _sharesFlow.value = list
    }

    private companion object {
      const val KEY_SHARES = "shares"
      const val KEY_EMAIL = "account_email"
      const val KEY_ACCOUNT = "synced_account"
      const val KEY_CHECK_ACCOUNT = "check_account"
      const val KEY_CHANGES = "changes_token"
      const val KEY_UPLOAD = "upload_"
      const val KEY_SHARED_PENDING = "shared_pending"
      const val KEY_FORMAT_2 = "write_format_2"
      const val KEY_FORMAT_2_CHOSEN = "write_format_2_chosen"
      const val KEY_BACKGROUND = "background_sync"
      const val KEY_BACKGROUND_ERROR = "background_error"
      const val KEY_KNOWN = "known_"
      const val KEY_PENDING_DELETES = "pending_remote_deletes"
      const val KEY_ENABLED = "enabled"
      const val KEY_PROVIDER = "provider"
      const val KEY_ROOT = "root_folder_id"
      const val KEY_LAST = "last_sync_at"
    }
  }
