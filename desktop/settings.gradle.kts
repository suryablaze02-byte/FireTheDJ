// The Windows app: its own build, so the Android one is untouched. It compiles the phone app's sources
// (see build.gradle.kts). Run from the repository root:  ./gradlew -p desktop run
pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral(); maven("https://jitpack.io") }
}
rootProject.name = "FireTheDJ-Windows"
