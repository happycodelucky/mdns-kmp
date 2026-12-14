/*
 * mdns — :mdns-browser-testing module (renamed to :<name>-testing by init).
 *
 * Public, scriptable test fakes and helpers for consumers of `:mdns-browser`. Same module
 * shape as `:mdns-browser` via the `mdns.kmp-library` convention plugin;
 * published in lockstep (same group / version / pipeline) via
 * `mdns.publish`. Consumers wire it on `testImplementation` (or KMP
 * `commonTest` deps); the production `:mdns-browser` artifact does not depend on it.
 *
 * No XCFramework and no SKIE `produceDistributableFramework()`: test code is
 * consumed as KMP klibs from Maven Central, not via SPM. The Apple targets exist
 * so KMP consumers can resolve this module from their Apple test source sets, but
 * we don't ship a binary framework for it.
 */

plugins {
    id("mdns.kmp-library")
    id("mdns.publish")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // `api` so consumers writing `testImplementation(<name>-testing)` get
            // the public `:mdns-browser` types transitively — they will assert against them.
            api(project(":mdns-browser"))
            // FakeMdnsBrowser implements `browse(): Result<Unit>`, so declare
            // KotlinResult directly rather than leaning on `:mdns-browser`'s transitive `api`.
            api(libs.kotlinresult)

            api(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.atomicfu)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
        }

        getByName("androidHostTest").dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
        }
    }
}

skie {
    // Swift bundling ON so KotlinResult's bundled Swift compiles into
    // MdnsBrowserTestingKit. This module has no Swift sources of its own.
    swiftBundling {
        enabled.set(true)
    }
}

// Export KotlinResult into MdnsBrowserTestingKit. Required whenever a framework
// links KotlinResult with Swift bundling enabled.
kotlin {
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
        binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.Framework>().configureEach {
            export(libs.kotlinresult)
        }
    }
}

mavenPublishing {
    pom {
        name.set("mDNS Testing")
        description.set(
            "Test fakes and helpers for the mdns library: scriptable " +
                "doubles for consumers writing tests against the public API.",
        )
    }
}
