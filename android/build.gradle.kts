plugins {
    kotlin("jvm") version "2.3.20" apply false
}

val bankaiVersion = providers.gradleProperty("bankaiVersion").get()

// Licence and notices shipped in META-INF of every published jar (binary, sources, javadoc):
// the repository's MIT licence, and NOTICE.md for the adapted MIT code in BankaiUDF.
val licenseFile = rootProject.file("../LICENSE")
val noticeFile = rootProject.file("NOTICE.md")
// Gradle skips a missing copy source without a word, which would ship jars with no notice.
listOf(licenseFile, noticeFile).forEach {
    require(it.isFile) { "Missing ${it.path}: every published jar must carry the licence and the notice." }
}

// Remote publishing is opt-in: credentials in the environment are not enough on their own,
// so a shell with a token exported can't make `./gradlew publish` live by accident.
val publishRemote = providers.gradleProperty("publishRemote").map { it.toBoolean() }.getOrElse(false)

subprojects {
    version = bankaiVersion

    repositories {
        mavenCentral()
    }

    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "java-library") // the `api` configuration
    apply(plugin = "maven-publish")

    extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
        // Aligned with Android consumers (JDK 17): class files at version 61.
        jvmToolchain(17)
        // Strict explicit-API mode: every public declaration states its visibility (and
        // return type), so nothing joins the published API by default.
        explicitApi()
    }

    extensions.configure<JavaPluginExtension> {
        withSourcesJar()
        withJavadocJar() // Maven Central requires one; empty for Kotlin sources until Dokka is added
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }

    tasks.withType<Jar>().configureEach {
        metaInf {
            from(licenseFile)
            from(noticeFile)
        }
    }

    extensions.configure<PublishingExtension> {
        publications {
            create<MavenPublication>("maven") {
                from(components["java"])
                artifactId = project.name
                pom {
                    name.set(project.name)
                    // Lazy: each module's script sets `description` after this block runs.
                    description.set(provider { project.description })
                    url.set("https://github.com/zheref/bankai-library")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://github.com/zheref/bankai-library/blob/main/LICENSE")
                        }
                    }
                    developers {
                        developer {
                            id.set("zheref")
                            name.set("Sergio Daniel Lozano")
                        }
                    }
                    scm {
                        url.set("https://github.com/zheref/bankai-library")
                        connection.set("scm:git:https://github.com/zheref/bankai-library.git")
                    }
                }
            }
        }
        repositories {
            // GitHub Packages, registered only on an explicit opt-in (-PpublishRemote=true)
            // with credentials supplied by the release job. Choosing the public registry
            // (GitHub Packages or Maven Central) is the maintainer's call at publish time;
            // see android/README.md. publishToMavenLocal needs neither.
            if (publishRemote) {
                val ghUser = providers.environmentVariable("GITHUB_ACTOR")
                val ghToken = providers.environmentVariable("GITHUB_TOKEN")
                if (!ghUser.isPresent || !ghToken.isPresent) {
                    throw GradleException(
                        "-PpublishRemote=true needs GITHUB_ACTOR and GITHUB_TOKEN in the environment."
                    )
                }
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/zheref/bankai-library")
                    credentials {
                        username = ghUser.get()
                        password = ghToken.get()
                    }
                }
            }
        }
    }
}
