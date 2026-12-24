plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}

// Keep Gradle build outputs outside OneDrive to prevent sync file-locking
val localBuildRoot = file("${System.getenv("LOCALAPPDATA") ?: System.getProperty("java.io.tmpdir")}/nineeightsixfour-build")
layout.buildDirectory.set(file("$localBuildRoot/root"))
subprojects {
    layout.buildDirectory.set(file("$localBuildRoot/${project.name}"))
}
