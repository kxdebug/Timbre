plugins {
  id("voice.library")
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.metro)
}

kotlin {
  explicitApi()
}

dependencies {
  implementation(projects.core.cloudDrive)
  implementation(projects.core.strings)
  implementation(libs.okhttp)
  implementation(libs.serialization.json)
  testImplementation(libs.mockwebserver)
}
