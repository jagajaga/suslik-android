// meeting-sync's meetingsync-ui (Compose screens: recordings, detail, speakers and voice naming, player,
// people, map), shared with the Meeting Sync app: sources from the pinned submodule.
plugins {
  id("java-toolchain-convention")
  id(libs.plugins.android.library.get().pluginId)
  id("org.jetbrains.kotlin.plugin.compose")
  id("tgx-module")
}

val shared = "../../third_party/meeting-sync/android/meetingsync-ui/src/main"

android {
  namespace = "me.jagajaga.meetingsync.ui"
  buildFeatures { compose = true }
  sourceSets {
    named("main") {
      java.directories += "$shared/java"
      kotlin.directories += "$shared/java"
    }
  }
}

dependencies {
  api(project(":meetingsync-core"))
  api(platform(libs.compose.bom))
  api(libs.compose.ui)
  api(libs.compose.material3)
  implementation(libs.compose.icons)
  implementation(libs.compose.ui.tooling.preview)
  api(libs.androidx.activity.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.maplibre)
}
