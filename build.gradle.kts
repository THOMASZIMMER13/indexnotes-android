plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.hilt.android) apply false
  alias(libs.plugins.compose.compiler) apply false
  id("com.google.devtools.ksp") version "2.3.12" apply false
}
