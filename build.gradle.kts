plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.kotlin.serialization) apply false
}

extra["toolboxVersionCode"] = 67
extra["toolboxVersionName"] = "2.8.2"
