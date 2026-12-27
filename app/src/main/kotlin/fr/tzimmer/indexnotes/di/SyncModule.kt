package fr.tzimmer.indexnotes.di

import com.squareup.moshi.Moshi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.data.sync.DriveApi
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** Le client HTTP et le JSON de la synchronisation Google Drive. */
@Module
@InstallIn(SingletonComponent::class)
object SyncModule {
  @Provides
  @Singleton
  fun provideMoshi(): Moshi = Moshi.Builder().build()

  @Provides
  @Singleton
  fun provideOkHttp(): OkHttpClient =
    OkHttpClient
      .Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      // a slow network sending a piece of a file
      .writeTimeout(60, TimeUnit.SECONDS)
      .build()

  @Provides
  @Singleton
  fun provideDriveApi(
    client: OkHttpClient,
    moshi: Moshi,
  ): DriveApi = DriveApi(client, moshi)
}
