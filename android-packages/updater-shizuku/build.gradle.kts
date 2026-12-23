import java.io.File

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

val repoVersion: String = File(rootDir, "../VERSION").takeIf { it.exists() }?.readText()?.trim().orEmpty().ifEmpty { "8.4.0" }
group = "de.faserf"
version = repoVersion

android {
    namespace = "de.faserf.updater.shizuku"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api(project(":updater-core"))
    compileOnly("dev.rikka.shizuku:api:13.1.5")
}

afterEvaluate {
    publishing {
        publications { create<MavenPublication>("release") { from(components["release"]); groupId = "de.faserf"; artifactId = "updater-shizuku"; version = repoVersion } }
        repositories { maven { name = "GitHubPackages"; url = uri("https://maven.pkg.github.com/FaserF/repo-template"); credentials { username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).getOrElse(""); password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).getOrElse("") } } }
    }
}
