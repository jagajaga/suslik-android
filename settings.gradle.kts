@file:Suppress("UnstableApiUsage", "AvoidApplyPluginMethod")

apply(from = "properties.gradle.kts")

pluginManagement {
  repositories {
    google()
    mavenCentral()
    maven(url = "https://jitpack.io")
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
    maven(url = "https://jitpack.io")
    if (extra["huawei"] == true) {
      maven(url = "https://developer.huawei.com/repo/")
    }
  }
}

rootProject.name = "tgx"
includeBuild("vkryl/annotation")
include(
  ":tdlib",
  ":sus",
  ":meetingsync-core",

  ":vkryl:td",
  ":vkryl:android",
  ":vkryl:leveldb",
  ":vkryl:core",

  ":extension:bridge",
  ":extension:${extra["extension"]}",

  ":app",

  ":tests:baseline-profile",
  ":tests:core",
  ":tests:ui",
  ":tests:benchmark",
  ":tests:microbenchmark"
)

// Meetings: the shared Android module from the meeting-sync project (API, uploader, folder watcher), kept in
// meetingsync/core (see meetingsync/README.md).
project(":meetingsync-core").projectDir = file("meetingsync/core")
