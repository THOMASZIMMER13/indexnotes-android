plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.hilt.android)
  id("com.google.devtools.ksp")
  id("org.jmailen.kotlinter") version "6.0.0"
}

// whisper.cpp needs the NDK: built on the CI (or with -Pwhisper), not for a quick local check
val withWhisper = System.getenv("CI") != null || project.hasProperty("whisper")

android {
  namespace = "fr.tzimmer.indexnotes"
  compileSdk {
    version = release(37) { minorApiLevel = 1 }
  }
  buildToolsVersion = "37.0.0"

  defaultConfig {
    applicationId = "fr.tzimmer.indexnotes"
    minSdk = 28
    targetSdk = 37
    // the number of the CI run: each APK is above the one before. Its name is the version of
    // gradle.properties, alone for a release (tag v…), with "essai" otherwise.
    val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
    val version = providers.gradleProperty("indexnotes.version").get()
    versionCode = 1 + run
    versionName = if (System.getenv("GITHUB_REF_TYPE") == "tag") version else "$version (essai $run)"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // the commit this APK was built from (GitHub's on the CI, "dev" locally)
    buildConfigField("String", "GIT_SHA", "\"${System.getenv("GITHUB_SHA") ?: "dev"}\"")

    // Whisper (whisper.cpp) for 64-bit ARM phones only; the other libraries keep all processors
    if (withWhisper) {
      externalNativeBuild {
        cmake {
          abiFilters += "arm64-v8a"
          arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static")
        }
      }
    }
  }

  if (withWhisper) {
    externalNativeBuild {
      cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
      }
    }
  }

  // The release key comes from the CI's secrets (RELEASE_STORE_FILE and the others); without
  // them, the release build is signed with the debug key so it can still be installed.
  signingConfigs {
    if (project.hasProperty("RELEASE_STORE_FILE")) {
      create("release") {
        storeFile = file(project.property("RELEASE_STORE_FILE") as String)
        storePassword = project.property("RELEASE_STORE_PASSWORD") as String?
        keyAlias = project.property("RELEASE_KEY_ALIAS") as String?
        keyPassword = project.property("RELEASE_KEY_PASSWORD") as String?
      }
    }
  }

  buildTypes {
    release {
      // R8 : code et ressources inutilisés retirés, APK bien plus léger et démarrage plus rapide
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    }
    debug {
      applicationIdSuffix = ".debug"
      versionNameSuffix = " (debug)"
    }
  }

  // google: Google Drive and the photo reader, through the Play services. libre: without any of
  // it, the sync goes through WebDAV (for IzzyOnDroid and F-Droid).
  flavorDimensions += "services"
  productFlavors {
    create("google") {
      dimension = "services"
      isDefault = true
    }
    create("libre") {
      dimension = "services"
      applicationIdSuffix = ".libre"
      versionNameSuffix = "-libre"
    }
  }

  // the list of libraries that AGP adds to the APK is encrypted for Google Play: unreadable to
  // anyone else, and refused by F-Droid
  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
  }

  buildFeatures {
    buildConfig = true
    compose = true
  }

  testOptions {
    unitTests.all { it.useJUnitPlatform() }
  }

  lint {
    abortOnError = true
  }
}

java {
  toolchain {
    languageVersion = JavaLanguageVersion.of(25)
  }
}

ksp {
  // the schema of each database version, kept for migrations
  arg("room.schemaLocation", "$projectDir/schemas")
}

// google and libre write the same schema file: one after the other, or one reads it half written
abstract class SchemaTurn : BuildService<BuildServiceParameters.None>

val schemaTurn = gradle.sharedServices.registerIfAbsent("schemaTurn", SchemaTurn::class) { maxParallelUsages = 1 }
tasks.matching { it.name.startsWith("ksp") }.configureEach { usesService(schemaTurn) }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.ui)
  implementation(libs.androidx.ui.graphics)
  implementation(libs.androidx.ui.tooling.preview)
  implementation(libs.androidx.material3)
  implementation(libs.androidx.material.icons.extended)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.hilt.navigation.compose)
  implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
  // la synchronisation en arrière-plan, toutes les 15 minutes
  implementation(libs.androidx.work.runtime)
  implementation(libs.hilt.android)
  ksp(libs.hilt.android.compiler)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)
  // SQLite compilé dans l'app : FTS5 et trigrammes pour la recherche, partout la même version
  implementation(libs.androidx.sqlite.bundled)

  // synchronisation : l'autorisation de Google Drive (drive.file) ; HTTP et JSON pour Drive et WebDAV
  "googleImplementation"(libs.play.services.auth)
  implementation(libs.okhttp)
  implementation(libs.moshi)

  // verrouillage d'une note : empreinte, visage ou code du téléphone
  implementation(libs.androidx.biometric)
  implementation(libs.bouncycastle.prov)
  "googleImplementation"(libs.mlkit.text.recognition)

  // le widget d'écran d'accueil : « Nouvelle note » et les notes épinglées
  implementation(libs.androidx.glance.appwidget)
  implementation(libs.androidx.glance.material3)
  ksp(libs.moshi.kotlin.codegen)

  testImplementation(libs.junit.jupiter)
  testImplementation(libs.mockwebserver)
  testRuntimeOnly(libs.junit.platform.launcher)
  testImplementation(libs.mockk)
  testImplementation(libs.kotlinx.coroutines.test)

  // tests sur émulateur : migrations de la base, écrans avec vérifications d'accessibilité
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.ui.test.junit4)
  androidTestImplementation(libs.androidx.ui.test.junit4.accessibility)
  debugImplementation(libs.androidx.ui.test.manifest)
}
