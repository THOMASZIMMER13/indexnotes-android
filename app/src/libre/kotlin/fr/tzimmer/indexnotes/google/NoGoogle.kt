package fr.tzimmer.indexnotes.google

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.apps.OtherAppState
import fr.tzimmer.indexnotes.data.apps.OtherApps
import fr.tzimmer.indexnotes.data.apps.presenceOf
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.sync.AuthOutcome
import fr.tzimmer.indexnotes.data.sync.GoogleAccess
import fr.tzimmer.indexnotes.data.update.AppRelease
import fr.tzimmer.indexnotes.data.update.AppUpdates
import fr.tzimmer.indexnotes.data.update.UpdateState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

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
    override val proposed: StateFlow<AppRelease?> = MutableStateFlow(null)

    override fun proposalAnswered() = Unit

    override fun setAutomatic(enabled: Boolean) = Unit

    override fun onOpened() = Unit

    override fun check() = Unit

    override fun putOff(release: AppRelease) = Unit

    override fun mayInstall() = false

    override fun install(release: AppRelease) = Unit

    override fun cancel() = Unit
  }

/** A store does not let its apps install others: their pages are opened instead. */
@Singleton
class AppPages
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
  ) : OtherApps {
    override val installsThem = false

    private val _states = MutableStateFlow(OtherApp.entries.associateWith { presenceOf(context, it) })
    override val states: StateFlow<Map<OtherApp, OtherAppState>> = _states.asStateFlow()

    override fun refresh() {
      _states.value = OtherApp.entries.associateWith { presenceOf(context, it) }
    }

    override fun mayInstall() = false

    override fun look(app: OtherApp) = Unit

    override fun giveUp(app: OtherApp) = Unit

    override fun install(app: OtherApp) = Unit

    override fun cancel() = Unit
  }

private const val NOT_HERE = "Not in this version"
