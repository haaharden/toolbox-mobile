import java.security.MessageDigest
import java.util.Base64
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

val releaseApkFile = layout.buildDirectory.file("outputs/apk/release/app-release.apk")
val releaseSha256File = layout.buildDirectory.file("outputs/apk/release/app-release.apk.sha256")
val releaseManifestFile = layout.buildDirectory.file("outputs/apk/release/latest.json")
val releaseVersionName = rootProject.extra["toolboxVersionName"] as String
val releaseVersionCode = rootProject.extra["toolboxVersionCode"] as Int

val writeReleaseManifest = tasks.register("writeReleaseManifest") {
  dependsOn("packageRelease")
  val apkFileProvider = releaseApkFile
  val sha256FileProvider = releaseSha256File
  val manifestFileProvider = releaseManifestFile
  val versionName = releaseVersionName
  val versionCode = releaseVersionCode
  inputs.file(apkFileProvider)
  inputs.property("versionName", versionName)
  inputs.property("versionCode", versionCode)
  outputs.files(sha256FileProvider, manifestFileProvider)

  doLast {
    val apk = apkFileProvider.get().asFile
    if (!apk.isFile || apk.length() <= 0L) {
      throw GradleException("Missing release APK: ${apk.absolutePath}")
    }
    val sha256 = MessageDigest.getInstance("SHA-256")
    val sha512 = MessageDigest.getInstance("SHA-512")
    apk.inputStream().use { input ->
      val buf = ByteArray(16 * 1024)
      while (true) {
        val read = input.read(buf)
        if (read < 0) break
        sha256.update(buf, 0, read)
        sha512.update(buf, 0, read)
      }
    }
    val sha256Hex = sha256.digest().joinToString("") { "%02x".format(it) }
    val sha512Base64 = Base64.getEncoder().encodeToString(sha512.digest())
    val escapedVersion = versionName.replace("\\", "\\\\").replace("\"", "\\\"")
    val escapedFile = apk.name.replace("\\", "\\\\").replace("\"", "\\\"")

    sha256FileProvider.get().asFile.writeText("$sha256Hex  ${apk.name}\n", Charsets.UTF_8)
    manifestFileProvider.get().asFile.writeText(
      buildString {
        appendLine("{")
        appendLine("  \"versionName\": \"$escapedVersion\",")
        appendLine("  \"versionCode\": $versionCode,")
        appendLine("  \"file\": \"$escapedFile\",")
        appendLine("  \"size\": ${apk.length()},")
        appendLine("  \"sha512\": \"$sha512Base64\",")
        appendLine("  \"sha256\": \"$sha256Hex\"")
        append("}\n")
      },
      Charsets.UTF_8,
    )
  }
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
  dependsOn(writeReleaseManifest)
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  implementation(project(":platform:sdk"))
  implementation(project(":platform:ui"))


  // v1 plugins and their receivers are solely compatibility fixtures for offline tests.
  rootProject.subprojects.filter { it.path.startsWith(":plugins:") }.forEach {
    testImplementation(project(it.path))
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
