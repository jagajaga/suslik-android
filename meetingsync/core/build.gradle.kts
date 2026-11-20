// meetingsync-core (server API, upload logic, folder watcher, resumable uploader), taken from the
// meeting-sync project (see meetingsync/README.md) and built with Suslik's toolchain.
plugins {
  id("java-toolchain-convention")
  id(libs.plugins.android.library.get().pluginId)
  id("tgx-module")
}

android {
  namespace = "me.jagajaga.meetingsync.core"
}

dependencies {
  api(libs.androidx.work.runtime.latest)
  api(libs.androidx.core.ktx.latest)
  api(libs.okhttp.latest)
}
