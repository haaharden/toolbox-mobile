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
  inputs.dir(layout.projectDirectory.dir("contract/golden")).withPathSensitivity(PathSensitivity.RELATIVE)
}
