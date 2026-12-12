import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

val keystorePropsFile = rootProject.file("keystore/keystore.properties")
val keystoreProps = Properties().apply {
  if (keystorePropsFile.isFile) {
    keystorePropsFile.inputStream().use { load(it) }
  }
}
val releaseKeystore = keystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }?.let { rootProject.file(it) }
val releaseSigningProblem = when {
  !keystorePropsFile.isFile -> "Release signing requires keystore/keystore.properties."
  releaseKeystore == null -> "Release signing requires storeFile in keystore/keystore.properties."
  !releaseKeystore.isFile -> "Release signing keystore file is missing: $releaseKeystore"
  else -> listOf("storePassword", "keyAlias", "keyPassword")
    .firstOrNull { keystoreProps.getProperty(it).isNullOrBlank() }
    ?.let { "Release signing requires $it in keystore/keystore.properties." }
}

android {
  namespace = "com.self.toolbox"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.self.toolbox"
    minSdk = 29
    targetSdk = 35
    versionCode = rootProject.extra["toolboxVersionCode"] as Int
    versionName = rootProject.extra["toolboxVersionName"] as String
  }

  signingConfigs {
    create("release") {
      storeFile = releaseKeystore
      storePassword = keystoreProps.getProperty("storePassword")
      keyAlias = keystoreProps.getProperty("keyAlias")
      keyPassword = keystoreProps.getProperty("keyPassword")
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      signingConfig = signingConfigs.getByName("release")
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
      )
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  packaging {
    resources {
      merges += "META-INF/services/com.self.toolbox.pluginapi.ToolboxPlugin"
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }

  testOptions {
    unitTests.isReturnDefaultValues = true
  }
}

// Both APK and bundle packaging require signing, even if AGP considers the config incomplete.
val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
  val problem = releaseSigningProblem
  doLast { if (problem != null) throw GradleException(problem) }
}
tasks.matching { it.name in setOf("validateSigningRelease", "packageRelease", "packageReleaseBundle") }.configureEach {
  dependsOn(verifyReleaseSigning)
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  implementation(project(":platform:sdk"))
  implementation(project(":platform:ui"))
  implementation(project(":platform:shell-components"))

  // Both APK variants include every built-in plugin as an Android library.
  rootProject.subprojects.filter { it.path.startsWith(":plugins:") }.forEach {
    implementation(project(it.path))
  }

  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.activity.compose)

  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  debugImplementation(libs.androidx.compose.ui.tooling)

  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)
  implementation("com.google.android.gms:play-services-auth:21.4.0")

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
