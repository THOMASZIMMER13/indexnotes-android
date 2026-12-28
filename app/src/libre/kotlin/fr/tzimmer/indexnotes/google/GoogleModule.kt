package fr.tzimmer.indexnotes.google

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.data.apps.OtherApps
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.sync.GoogleAccess
import fr.tzimmer.indexnotes.data.update.AppUpdates

/** The "libre" version: nothing from Google, the sync goes through WebDAV, and the store updates the app. */
@Module
@InstallIn(SingletonComponent::class)
interface GoogleModule {
  @Binds
  fun googleAccess(access: NoGoogleAccess): GoogleAccess

  @Binds
  fun imageText(reader: NoImageText): ImageText

  @Binds
  fun updates(updates: StoreUpdates): AppUpdates

  @Binds
  fun otherApps(apps: AppPages): OtherApps
}
