plugins {
  id("voice.library")
  id("voice.compose")
  alias(libs.plugins.metro)
}

android {
  namespace = "voice.features.podcast"
}

dependencies {
  implementation(projects.core.ui)
  implementation(projects.core.common)
  implementation(projects.core.strings)
  implementation(projects.core.data.api)
  implementation(projects.core.online)
  implementation(projects.core.playback)
  implementation(projects.core.podcast)
  implementation(projects.navigation)
  implementation(libs.datastore)
  implementation(libs.coil)

  testImplementation(libs.molecule)
  testImplementation(libs.turbine)
  testImplementation(libs.coroutines.test)
  testImplementation(libs.bundles.testing.jvm)
}
