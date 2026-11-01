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
      // The few material-icons-extended icons the app uses, copied verbatim (Apache-2.0) from
      // material-icons-extended-android 1.7.6 sources (compose BOM 2024.12.01) into their original
      // packages: the full artifact is ~11 400 dex classes. A new extended icon -> copy its file here
      // (only icons that material-icons-core lacks, or it is a redeclaration).
      kotlin.directories += "../icons"
    }
  }
}

dependencies {
  api(project(":meetingsync-core"))
  api(platform(libs.compose.bom))
  api(libs.compose.ui)
  api(libs.compose.material3)
  api(libs.compose.icons.core) // + ../icons; api: the app uses both
  implementation(libs.compose.ui.tooling.preview)
  api(libs.androidx.activity.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.maplibre)
}
