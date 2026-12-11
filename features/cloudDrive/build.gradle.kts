plugins {
  id("voice.library")
  id("voice.compose")
  alias(libs.plugins.metro)
}

dependencies {
  implementation(projects.core.ui)
  implementation(projects.core.common)
  implementation(projects.core.strings)
  implementation(projects.core.cloudDrive)
  implementation(projects.core.data.api)
  implementation(projects.core.playback)
  implementation(libs.datastore)
  implementation(projects.navigation)
  implementation(libs.androidxCore)
  testImplementation(libs.molecule)
  testImplementation(libs.turbine)
}
