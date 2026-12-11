plugins {
  id("voice.library")
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.metro)
}

dependencies {
  implementation(projects.core.common)
  implementation(projects.core.data.api)
  implementation(projects.core.documentfile)
  implementation(libs.datastore)
  implementation(libs.serialization.json)
  implementation(libs.media3.datasource)
  implementation(libs.okhttp)
  testImplementation(libs.mockwebserver)
}
