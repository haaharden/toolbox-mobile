plugins {
  id("toolbox.plugin.android")
}

android {
  namespace = "com.self.phonetodo"
  defaultConfig {
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  sourceSets.getByName("androidTest").assets.srcDir("contract/golden/cases")
}

dependencies {
  implementation("com.google.code.gson:gson:2.11.0")
  // Exercise the SQL in JVM tests only. Android uses the built-in SQLite driver.
  testImplementation("org.xerial:sqlite-jdbc:3.55.0.0")
  androidTestImplementation("androidx.test:runner:1.7.0")
  androidTestImplementation("androidx.test.ext:junit:1.3.0")
}

tasks.withType<Test>().configureEach {
  // ArchitectureGuardTest reads imports directly, including changes erased by compilation.
  inputs.dir(layout.projectDirectory.dir("src/main/kotlin")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/phone-usage-tiers.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/exercise-scoring.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/reward-catalog.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/sync-contract.md")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/reward-item.sample.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/reward-entitlement.sample.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.dir(layout.projectDirectory.dir("contract/golden")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/drive/diet.json")).withPathSensitivity(PathSensitivity.RELATIVE)
}
