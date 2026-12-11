plugins {
  id("voice.library")
  alias(libs.plugins.metro)
  alias(libs.plugins.kotlin.serialization)
}

kotlin {
  explicitApi()
}

dependencies {
  implementation(projects.core.common)
  implementation(projects.core.data.api)
  implementation(projects.core.initializer)
  implementation(projects.core.logging.api)
  implementation(projects.core.online)
  implementation(projects.core.strings)

  implementation(libs.datastore)
  implementation(libs.okhttp)
  implementation(libs.serialization.json)

  testImplementation(libs.coroutines.test)
  testImplementation(libs.mockwebserver)
}
