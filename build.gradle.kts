plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}

// Keep Gradle build outputs outside iCloud-synced ~/Documents on macOS
// so iCloud never generates duplicate "* 2.*" / "* 3.*" conflict files inside build/.
if (System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)) {
    val externalBuildRoot = file("${System.getProperty("user.home")}/Library/Caches/luma-build")
    val safeName = project.name.replace(" ", "_")
    layout.buildDirectory.set(externalBuildRoot.resolve(safeName))
    subprojects {
        layout.buildDirectory.set(externalBuildRoot.resolve(name.replace(" ", "_")))
    }
}
