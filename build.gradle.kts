plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.kotlin.serialization) apply false
}

extra["toolboxVersionCode"] = 125
extra["toolboxVersionName"] = "0.2.52"
