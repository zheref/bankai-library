group = "io.zheref.bankai.core"
description = "Core Kotlin/JVM utilities of the Bankai library: feature flags, operation tracking, grouped lists, local-first repositories, date, duration, string and collection helpers, parity types."

dependencies {
    // api: kotlinx-datetime types (LocalTime, TimeZone, …) appear in public signatures.
    "api"("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
    // api: Flow, Job and CoroutineScope appear in RepositoryFlow's public signatures.
    // Same version BankaiUDF already declares, so the package carries one coroutines version.
    "api"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.6.4")

    "testImplementation"(kotlin("test"))
    "testImplementation"("junit:junit:4.13.2")
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.6.4")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        freeCompilerArgs.add("-opt-in=kotlin.time.ExperimentalTime")
    }
}
