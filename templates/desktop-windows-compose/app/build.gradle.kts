// SPDX-License-Identifier: MIT
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    jvmToolchain(25)
}

val faserfKitVersion = "10.1.0"
val composeDcompVersion = "0.5.0"

val dcompShims = configurations.create("dcompShims") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("dev.edde746:compose-dcomp-host:$composeDcompVersion")
    dcompShims("dev.edde746:compose-dcomp-shims:$composeDcompVersion")

    implementation("de.faserf:desktop-shell-core:$faserfKitVersion")
    implementation("de.faserf:desktop-windows-core:$faserfKitVersion")
    implementation("de.faserf:app-control-core:$faserfKitVersion")

    testImplementation("junit:junit:4.13.2")
}

abstract class DropShimmedClasses : TransformAction<DropShimmedClasses.Parameters> {
    interface Parameters : TransformParameters {
        @get:InputFiles
        @get:PathSensitive(PathSensitivity.NAME_ONLY)
        val shims: ConfigurableFileCollection
    }

    @get:InputArtifact
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val jar: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val input = jar.get().asFile
        val shimJars = parameters.shims.files
        if (shimJars.any { it.name == input.name }) { outputs.file(input); return }
        val shimmed = shimJars.flatMapTo(HashSet()) { s ->
            ZipFile(s).use { z -> z.entries().asSequence().map { it.name }.filter { it.endsWith(".class") }.toList() }
        }
        val drops = ZipFile(input).use { z -> z.entries().asSequence().any { it.name in shimmed } }
        if (!drops) { outputs.file(input); return }
        ZipFile(input).use { zip ->
            ZipOutputStream(outputs.file(input.name).outputStream()).use { out ->
                for (entry in zip.entries()) {
                    if (entry.name in shimmed) continue
                    out.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
                    zip.getInputStream(entry).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
    }
}

val shimmedAttr = Attribute.of("de.faserf.shimmed-classes", String::class.java)
dependencies {
    attributesSchema { attribute(shimmedAttr) }
    artifactTypes.getByName("jar").attributes.attribute(shimmedAttr, "kept")
    registerTransform(DropShimmedClasses::class) {
        from.attribute(shimmedAttr, "kept")
        to.attribute(shimmedAttr, "dropped")
        parameters.shims.from(dcompShims)
    }
}
configurations.matching { it.name in setOf("runtimeClasspath", "testRuntimeClasspath") }
    .configureEach { attributes.attribute(shimmedAttr, "dropped") }

compose.desktop.application {
    mainClass = "de.faserf.app.MainKt"
    jvmArgs += listOf("--enable-native-access=ALL-UNNAMED", "-XX:+UseCompactObjectHeaders")
    nativeDistributions {
        packageName = "DesktopStarter"
        packageVersion = "1.0.0"
        modules("java.net.http", "jdk.httpserver", "jdk.crypto.mscapi")
        modules.remove("java.desktop")
        windows { iconFile.set(project.file("icons/DesktopStarter.ico")) }
    }
}
