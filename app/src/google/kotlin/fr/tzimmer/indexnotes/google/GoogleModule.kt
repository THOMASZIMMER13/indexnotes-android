package fr.tzimmer.indexnotes.google

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.sync.GoogleAccess

/** What this version takes from the Play services: Google Drive sign-in and reading photos. */
@Module
@InstallIn(SingletonComponent::class)
interface GoogleModule {
  @Binds
  fun googleAccess(access: DriveAuth): GoogleAccess

  @Binds
  fun imageText(reader: MlKitImageText): ImageText
}
