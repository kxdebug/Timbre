#!/usr/bin/env kotlin
@file:DependsOn("com.github.ajalt.clikt:clikt-jvm:5.1.0")

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.validate
import java.io.File

class NewFeatureModule : CliktCommand() {

  private val name: String by argument("The new module name, i.e. :unicorn:wings")
    .validate { name ->
      val segments = name.removePrefix(":").split(":")
      val valid = name.startsWith(":") && segments.all { segment ->
        segment.isNotEmpty() && segment.all { it.isLetter() }
      }
      if (!valid) {
        fail("Invalid module name")
      }
      if (File(segments.joinToString("/")).exists()) {
        fail("Module path already exists: $name")
      }
      val settingsGradle = File("settings.gradle.kts")
      if (!settingsGradle.isFile) {
        fail("Run this command from the repository root")
      }
      val included = Regex("""\binclude\s*\(([^)]*)\)""").findAll(settingsGradle.readText()).any { include ->
        Regex("""["']${Regex.escape(name)}["']""").containsMatchIn(include.groupValues[1])
      }
      if (included) {
        fail("Module is already registered: $name")
      }
    }
  private val components: List<String> by lazy {
    name.removePrefix(":").split(":")
  }

  override fun help(context: Context): String = "Creates a new feature module"
  override fun run() {
    val moduleRoot = File(components.joinToString(separator = "/"))

    check(moduleRoot.mkdirs()) { "Module path already exists or cannot be created: $name" }
    val buildGradle = File(moduleRoot, "build.gradle.kts")
    buildGradle.writeText(gradleContent())

    val packageName = components.joinToString(separator = ".")
    listOf("main", "test").forEach { sourceSet ->
      val srcFolder = File(moduleRoot, "src/$sourceSet/kotlin/voice/${packageName.replace(".", "/")}")
      srcFolder.mkdirs()
    }

    addModuleToSettingsGradle()
  }

  private fun addModuleToSettingsGradle() {
    val settingsGradle = File("settings.gradle.kts")
    val lines = settingsGradle.readLines().toMutableList()
    if (lines.last().isBlank()) {
      lines.removeLast()
    }
    lines += """include("$name")"""
    settingsGradle.writeText(lines.joinToString(separator = "\n"))
  }

  private fun gradleContent(): String {
    val plugins = buildList {
      add("voice.library")
    }

    return buildString {
      appendLine("plugins {")
      plugins.forEach { plugin ->
        appendLine("  id(\"$plugin\")")
      }
      appendLine("}")

      appendLine()
      appendLine(
        """
        dependencies {
          // todo
        }
        """.trimIndent(),
      )
    }
  }
}

NewFeatureModule().main(args)
