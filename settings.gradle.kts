pluginManagement {
  includeBuild("build-logic")
  repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "Toolbox"
include(":platform:sdk")
include(":platform:ui")
include(":platform:shell-components")
include(":plugins:zai")
include(":plugins:todo")
include(":app")
