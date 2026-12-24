plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.kotlin.serialization) apply false
}

extra["toolboxVersionCode"] = 108
extra["toolboxVersionName"] = "0.2.35"
