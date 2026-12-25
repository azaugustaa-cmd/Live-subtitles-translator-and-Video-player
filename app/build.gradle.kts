import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
}

android {
  namespace = "com.example"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "com.aistudio.subglass.vxqmrt"
    minSdk = 24
    targetSdk = 37
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      // Outside AI Studio debug.keystore is absent (it is gitignored), so fall back to the
      // default debug key that the Android Gradle Plugin generates.
      val hasStudioKeystore = rootProject.file("debug.keystore").exists()
      signingConfig = signingConfigs.getByName(if (hasStudioKeystore) "debugConfig" else "debug")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.media3.common)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.exoplayer.dash)
  implementation(libs.androidx.media3.exoplayer.hls)
  implementation(libs.androidx.media3.exoplayer.rtsp)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.play.services)
  implementation(libs.mlkit.language.id)
  implementation(libs.mlkit.text.recognition)
  implementation(libs.mlkit.text.recognition.chinese)
  implementation(libs.mlkit.text.recognition.devanagari)
  implementation(libs.mlkit.text.recognition.japanese)
  implementation(libs.mlkit.text.recognition.korean)
  implementation(libs.mlkit.translate)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.okhttp.mockwebserver)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}

abstract class GenerateOpenSourceAssetsTask : DefaultTask() {
  @get:InputDirectory
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val kotlinSourceDir: DirectoryProperty

  @get:InputDirectory
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val valuesResDir: DirectoryProperty

  @get:InputDirectory
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val xmlResDir: DirectoryProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val manifestFile: RegularFileProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val appBuildFile: RegularFileProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val rootBuildFile: RegularFileProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val settingsFile: RegularFileProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val versionCatalogFile: RegularFileProperty

  @get:InputFile
  @get:PathSensitive(PathSensitivity.NONE)
  abstract val licenseFile: RegularFileProperty

  @get:OutputDirectory
  abstract val outputDir: DirectoryProperty

  @TaskAction
  fun generate() {
    val rootOut = outputDir.get().asFile
    rootOut.deleteRecursively()
    val bundleRoot = File(rootOut, "opensource")
    val filesRoot = File(bundleRoot, "files")
    filesRoot.mkdirs()

    data class Entry(
      val path: String,
      val name: String,
      val category: String,
      val language: String,
      val lines: Int,
      val bytes: Long,
    )

    val entries = mutableListOf<Entry>()

    fun isExcluded(file: File): Boolean {
      val lower = file.name.lowercase()
      return lower == "firebase_applet_config.xml" ||
        lower == "google-services.json" ||
        lower.contains("secret") ||
        lower.contains("keystore") ||
        lower.startsWith(".env") ||
        lower.endsWith(".jks") ||
        lower.endsWith(".base64")
    }

    fun detectCategory(relPath: String): String = when {
      relPath == "LICENSE" -> "License"
      relPath.contains("/ui/") -> "UI"
      relPath.contains("/core/") -> "Core"
      relPath.contains("/data/") -> "Data"
      relPath.contains("/overlay/") -> "Overlay"
      relPath.startsWith("app/src/main/res/") -> "Resources"
      relPath.endsWith("AndroidManifest.xml") ||
        relPath.endsWith(".gradle.kts") ||
        relPath.endsWith(".toml") -> "Config"
      else -> "App"
    }

    fun detectLanguage(name: String): String = when {
      name.endsWith(".kts") -> "kts"
      name.endsWith(".kt") -> "kotlin"
      name.endsWith(".xml") -> "xml"
      name.endsWith(".toml") -> "toml"
      name == "LICENSE" -> "license"
      else -> "text"
    }

    fun addFile(relPath: String, file: File) {
      if (!file.isFile || isExcluded(file)) return
      val dest = File(filesRoot, relPath)
      dest.parentFile?.mkdirs()
      val content = file.readText(Charsets.UTF_8)
      dest.writeText(content, Charsets.UTF_8)
      val lineCount = if (content.isEmpty()) 0 else content.count { it == '\n' } + if (content.endsWith('\n')) 0 else 1
      entries.add(
        Entry(
          path = relPath,
          name = file.name,
          category = detectCategory(relPath),
          language = detectLanguage(file.name),
          lines = lineCount,
          bytes = content.toByteArray(Charsets.UTF_8).size.toLong(),
        )
      )
    }

    val ktRoot = kotlinSourceDir.get().asFile
    ktRoot.walkTopDown()
      .filter { it.isFile && it.extension == "kt" }
      .forEach { file ->
        val rel = "app/src/main/java/" + file.relativeTo(ktRoot).invariantSeparatorsPath
        addFile(rel, file)
      }

    val valRoot = valuesResDir.get().asFile
    valRoot.walkTopDown()
      .filter { it.isFile && it.extension == "xml" }
      .forEach { file ->
        val rel = "app/src/main/res/values/" + file.relativeTo(valRoot).invariantSeparatorsPath
        addFile(rel, file)
      }

    val xmlRoot = xmlResDir.get().asFile
    xmlRoot.walkTopDown()
      .filter { it.isFile && it.extension == "xml" }
      .forEach { file ->
        val rel = "app/src/main/res/xml/" + file.relativeTo(xmlRoot).invariantSeparatorsPath
        addFile(rel, file)
      }

    addFile("app/src/main/AndroidManifest.xml", manifestFile.get().asFile)
    addFile("app/build.gradle.kts", appBuildFile.get().asFile)
    addFile("build.gradle.kts", rootBuildFile.get().asFile)
    addFile("settings.gradle.kts", settingsFile.get().asFile)
    addFile("gradle/libs.versions.toml", versionCatalogFile.get().asFile)
    addFile("LICENSE", licenseFile.get().asFile)

    entries.sortWith(compareBy<Entry> { it.category }.thenBy { it.path })

    fun escapeJson(value: String): String = buildString(value.length + 8) {
      for (ch in value) {
        when (ch) {
          '\\' -> append("\\\\")
          '"' -> append("\\\"")
          '\n' -> append("\\n")
          '\r' -> append("\\r")
          '\t' -> append("\\t")
          else -> append(ch)
        }
      }
    }

    val json = buildString {
      append("[\n")
      entries.forEachIndexed { index, e ->
        append("  {")
        append("\"path\":\"${escapeJson(e.path)}\",")
        append("\"name\":\"${escapeJson(e.name)}\",")
        append("\"category\":\"${escapeJson(e.category)}\",")
        append("\"language\":\"${escapeJson(e.language)}\",")
        append("\"lines\":${e.lines},")
        append("\"bytes\":${e.bytes}")
        append("}")
        if (index < entries.lastIndex) append(",")
        append("\n")
      }
      append("]\n")
    }
    File(bundleRoot, "index.json").writeText(json, Charsets.UTF_8)
  }
}

androidComponents {
  onVariants { variant ->
    val capName = variant.name.replaceFirstChar { it.uppercase() }
    val genTask = tasks.register<GenerateOpenSourceAssetsTask>("generate${capName}OpenSourceAssets") {
      kotlinSourceDir.set(layout.projectDirectory.dir("src/main/java"))
      valuesResDir.set(layout.projectDirectory.dir("src/main/res/values"))
      xmlResDir.set(layout.projectDirectory.dir("src/main/res/xml"))
      manifestFile.set(layout.projectDirectory.file("src/main/AndroidManifest.xml"))
      appBuildFile.set(layout.projectDirectory.file("build.gradle.kts"))
      rootBuildFile.set(layout.projectDirectory.file("../build.gradle.kts"))
      settingsFile.set(layout.projectDirectory.file("../settings.gradle.kts"))
      versionCatalogFile.set(layout.projectDirectory.file("../gradle/libs.versions.toml"))
      licenseFile.set(layout.projectDirectory.file("../LICENSE"))
      outputDir.set(layout.buildDirectory.dir("generated/assets/openSource/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(
      genTask,
      GenerateOpenSourceAssetsTask::outputDir,
    )
  }
}
