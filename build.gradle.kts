plugins {
    kotlin("jvm") version "2.4.0"
    id("org.jetbrains.dokka") version "2.3.1"
    id("org.jetbrains.dokka-javadoc") version "2.3.1"
}

group = "cb.core"
version = "1.1.5"

repositories {
    mavenCentral()
}

// Build and run on JDK 25 for both Kotlin and Java compilation tasks.
kotlin {
    jvmToolchain(25)
}

dependencies {

    // libs.versions.toml dependencies
    implementation(libs.coroutines)

    // Align versions of all Kotlin components
    implementation(platform("org.jetbrains.kotlin:kotlin-bom"))

    // Use the Kotlin JDK standard library.
    implementation("org.jetbrains.kotlin:kotlin-stdlib")

    // JUnit (BOM aligns jupiter + platform launcher versions)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.platform.launcher)

}

tasks.test {
    useJUnitPlatform {
        excludeTags("slow")
    }
    // Fan fast tests across forked JVMs to use available cores.
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    testLogging {
        events("passed", "skipped", "failed")
    }
}

// Create a separate test task for slow/performance tests
tasks.register<Test>("slowTests") {
    group = "verification"
    description = "Runs slow integration and performance tests"

    // Wire up the test classes and runtime classpath. Without this a registered
    // Test task has no inputs and reports NO-SOURCE (silently running nothing).
    val testSourceSet = sourceSets.test.get()
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath

    // Include only tests marked with @Tag("slow")
    useJUnitPlatform {
        includeTags("slow")
    }

    testLogging {
        events("passed", "skipped", "failed")
    }
}

// Dokka (V2 plugin). Generate docs with `gradle dokkaGenerate`, or a single format with
// `dokkaGeneratePublicationHtml` / `dokkaGeneratePublicationJavadoc`.
// Output goes to build/dokka/html and build/dokka/javadoc (the plugin defaults).
dokka {
    dokkaSourceSets.configureEach {
        // Only public API is documented (the default documentedVisibilities).
        reportUndocumented.set(true)
        skipEmptyPackages.set(true)

        // Link to JDK documentation (aligned with the JDK 25 toolchain)
        jdkVersion.set(25)

        // Source links
        sourceLink {
            localDirectory.set(file("src/main/kotlin"))
            remoteUrl("https://github.com/jae49/caviar-blue-tools/tree/main/src/main/kotlin")
            remoteLineSuffix.set("#L")
        }
    }
}
