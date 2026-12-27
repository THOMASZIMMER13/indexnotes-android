package fr.tzimmer.indexnotes.google

import android.content.Intent
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.sync.AuthOutcome
import fr.tzimmer.indexnotes.data.sync.GoogleAccess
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

private const val NOT_HERE = "Not in this version"
