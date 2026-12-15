// Suslik core: the pure-Java org.drinkless.tdlib.Client that replaces native TDLib,
// mapping TdApi requests and updates onto suslik-gateway (HTTPS + WebSocket).
plugins {
  id("java-toolchain-convention")
  id(libs.plugins.android.library.get().pluginId)
  id("tgx-module")
}

dependencies {
  api(project(":tdlib"))
  implementation(libs.androidx.annotation)
  implementation(libs.okhttp.latest)
  // Circles (core/circles): ML-KEM-768 and X25519 for X-Wing sealing, SHA-3/SHAKE, Argon2id for the recovery code.
  implementation(libs.bouncycastle.prov)
  testImplementation(libs.junit)
  testImplementation("org.json:json:20260814")
  // Unicode transliteration for the demo search's tests (the app uses android.icu, the same ICU).
  testImplementation("com.ibm.icu:icu4j:79.1")
}

android {
  namespace = "me.jagajaga.suslik.core"

  defaultConfig {
    consumerProguardFiles("consumer-rules.pro")
  }

  testOptions {
    unitTests.isReturnDefaultValues = true
  }
}
