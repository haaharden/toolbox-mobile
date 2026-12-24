plugins {
  id("toolbox.plugin.android")
}

android {
  namespace = "com.self.phonetodo"
}

dependencies {
  implementation("com.google.code.gson:gson:2.11.0")
}

tasks.withType<Test>().configureEach {
  inputs.file(layout.projectDirectory.file("contract/phone-usage-tiers.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/exercise-scoring.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/reward-catalog.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/sync-contract.md")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/reward-item.sample.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/reward-entitlement.sample.json")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.dir(layout.projectDirectory.dir("contract/golden")).withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(layout.projectDirectory.file("contract/drive/diet.json")).withPathSensitivity(PathSensitivity.RELATIVE)
}
