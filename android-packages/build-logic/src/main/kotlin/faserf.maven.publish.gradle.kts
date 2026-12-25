// SPDX-License-Identifier: MIT
import org.gradle.api.publish.maven.MavenPublication

plugins {
    `maven-publish`
}

val repoVersion = resolveRepoVersion()
group = "de.faserf"
version = repoVersion

afterEvaluate {
    val targetComponent = components.findByName("release") ?: components.findByName("java")
    if (targetComponent != null) {
        publishing {
            publications {
                create<MavenPublication>("release") {
                    from(targetComponent)
                    groupId = "de.faserf"
                    artifactId = project.name
                    version = repoVersion
                }
            }
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/FaserF/repo-template")
                    credentials {
                        username = providers.gradleProperty("gpr.user")
                            .orElse(providers.environmentVariable("GITHUB_ACTOR"))
                            .getOrElse("")
                        password = providers.gradleProperty("gpr.key")
                            .orElse(providers.environmentVariable("GITHUB_TOKEN"))
                            .getOrElse("")
                    }
                }
            }
        }
    }
}
