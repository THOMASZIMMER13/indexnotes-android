package fr.tzimmer.indexnotes.google

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.data.apps.OtherApps
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.sync.GoogleAccess
import fr.tzimmer.indexnotes.data.update.AppUpdates

/**
 * What this version takes from the Play services: Google Drive sign-in and reading photos. It comes
 * from GitHub and not from a store: it also updates itself.
 */
@Module
@InstallIn(SingletonComponent::class)
interface GoogleModule {
  @Binds
  fun googleAccess(access: DriveAuth): GoogleAccess

  @Binds
  fun imageText(reader: MlKitImageText): ImageText

  @Binds
  fun updates(updates: GitHubUpdates): AppUpdates

  @Binds
  fun otherApps(apps: GitHubApps): OtherApps

  @Binds
  fun installer(installer: AndroidInstaller): UpdateInstaller
}
