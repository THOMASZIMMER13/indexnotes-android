package fr.tzimmer.indexnotes.google

import android.content.Intent
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.sync.AuthOutcome
import fr.tzimmer.indexnotes.data.sync.GoogleAccess
import fr.tzimmer.indexnotes.data.update.AppRelease
import fr.tzimmer.indexnotes.data.update.AppUpdates
import fr.tzimmer.indexnotes.data.update.UpdateState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException
import javax.inject.Inject

class NoGoogleAccess
  @Inject
  constructor() : GoogleAccess {
    override val available = false

    override suspend fun authorize(): AuthOutcome = AuthOutcome.Failed(NOT_HERE)

    override suspend fun clearToken(token: String) = Unit

    override fun fromConsent(data: Intent?): AuthOutcome = AuthOutcome.Failed(NOT_HERE)
  }

class NoImageText
  @Inject
  constructor() : ImageText {
    override val available = false

    override suspend fun read(image: File): String = throw IOException(NOT_HERE)
  }

/** This version comes from a store such as IzzyOnDroid, which updates it. */
class StoreUpdates
  @Inject
  constructor() : AppUpdates {
    override val available = false
    override val state: StateFlow<UpdateState> = MutableStateFlow(UpdateState.Idle)
    override val automatic: StateFlow<Boolean> = MutableStateFlow(false)
    override val putOff: StateFlow<String?> = MutableStateFlow(null)

    override fun setAutomatic(enabled: Boolean) = Unit

    override fun onOpened() = Unit

    override fun check() = Unit

    override fun putOff(release: AppRelease) = Unit

    override fun mayInstall() = false

    override fun install(release: AppRelease) = Unit

    override fun cancel() = Unit
  }

private const val NOT_HERE = "Not in this version"
