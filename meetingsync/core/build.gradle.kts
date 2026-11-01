// meeting-sync's meetingsync-core (server API, upload logic, folder watcher, resumable uploader), shared
// with the Meeting Sync app: sources from the pinned submodule, built with Suslik's toolchain.
plugins {
  id("java-toolchain-convention")
  id(libs.plugins.android.library.get().pluginId)
  id("tgx-module")
}

val shared = "../../third_party/meeting-sync/android/meetingsync-core/src/main"

android {
  namespace = "me.jagajaga.meetingsync.core"
  sourceSets {
    named("main") {
      java.directories += "$shared/java"
      kotlin.directories += "$shared/java"
      res.directories += "$shared/res"
      manifest.srcFile("$shared/AndroidManifest.xml")
    }
  }
}

dependencies {
  api(libs.androidx.work.runtime.latest)
  api(libs.androidx.core.ktx.latest)
  api(libs.okhttp.latest)
}
