plugins {
  id("voice.library")
  alias(libs.plugins.metro)
}

dependencies {
  implementation(projects.core.common)
  implementation(projects.core.initializer)
  implementation(projects.core.playback)
  implementation(projects.core.webdav)
  implementation(projects.core.logging.api)

  implementation(libs.lifecycle)
  implementation(libs.lifecycle.process)
  implementation(libs.work.runtime)
  implementation(libs.androidxCore)

  testImplementation(libs.bundles.testing.jvm)
}
