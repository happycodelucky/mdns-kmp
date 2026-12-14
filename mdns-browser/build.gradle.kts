/*
 * mdns — :mdns-browser module (renamed to :<name> by `mise run init`).
 *
 * The headless KMP library: business logic only, no UI dependencies
 * (CLAUDE.md §1, §7). The module shape — target matrix (incl. jvm()), apple
 * intermediate source set, Android library block, compiler options, SKIE
 * settings — comes from the `mdns.kmp-library`
 * convention plugin; Maven Central publishing comes from
 * `mdns.publish`. This script keeps only what is unique to the
 * module: dependencies, the KMMBridge SPM distribution config, and POM
 * name/description.
 */

plugins {
    id("mdns.kmp-library")
    id("mdns.publish")
    // KMMBridge (CLAUDE.md §8): aggregates the per-target Apple frameworks the
    // convention plugin declared into `MdnsKit.xcframework`, publishes the
    // release zip as a GitHub Release asset, and regenerates the root
    // Package.swift. The `.github` variant is a superset of the core plugin in
    // 1.2.x — applying both produces a duplicate-extension error, so only this.
    //
    // Do NOT redeclare `XCFramework("MdnsKit")` in the kotlin { } block:
    // KMMBridge auto-creates the aggregator from the framework binaries at
    // config time.
    alias(libs.plugins.kmmbridge.github)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // Kermit for logging — `implementation`, not `api`: logging is an
            // internal detail, so it isn't forced onto consumers' classpaths or
            // public API. Declared per module (not in the convention plugin) so a
            // module that doesn't log — like `:mdns-browser-testing` — carries no logger.
            // Drop it if your library doesn't log.
            implementation(libs.kermit)
            // `api`: MdnsBrowser exposes StateFlow and SharedFlow in its public API.
            api(libs.kotlinx.coroutines.core)
            // KotlinResult's `Result<T>` is what `browse()` returns, so `api`.
            // The Apple frameworks also `export` it (below) — see that block.
            api(libs.kotlinresult)
            implementation(libs.kotlinx.atomicfu)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(libs.kotest.assertions.core)
            implementation(libs.kotest.property)
            // The public test fakes from the sibling module.
            implementation(project(":mdns-browser-testing"))
        }

        androidMain.dependencies {
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.appcontext)
        }

        // androidHostTest is created by the convention plugin's
        // withHostTestBuilder. These test source sets don't inherit commonTest's
        // deps, so they're repeated.
        getByName("androidHostTest").dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(project(":mdns-browser-testing"))
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(project(":mdns-browser-testing"))
        }
    }
}

skie {
    build {
        // Xcode 26 requires .swiftinterface files in every framework slice
        // before xcodebuild -create-xcframework will accept them (exit 70
        // otherwise). produceDistributableFramework() enables Swift library
        // evolution so SKIE emits .swiftinterface alongside .swiftmodule.
        // `:mdns-browser-testing` doesn't need this — it isn't shipped as an XCFramework.
        produceDistributableFramework()
    }
    // Swift bundling ON so KotlinResult's bundled Swift (`KotlinResult+Swift.swift`:
    // `try r.get()`, `r.result(as:)`, `KotlinThrowable: Error`) compiles into
    // MdnsKit. `:mdns-browser` has no Swift sources of its own, so it adds no
    // Swift to its klib beyond KotlinResult's.
    swiftBundling {
        enabled.set(true)
    }
}

// Export KotlinResult into MdnsKit. Required, not optional: its bundled Swift
// references `KotlinResult` by plain name, which only resolves when exported
// ("cannot find type 'KotlinResult' in scope" otherwise). Any consumer
// framework that links this module needs the same export (README).
kotlin {
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
        binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.Framework>().configureEach {
            export(libs.kotlinresult)
        }
    }
}

// --- KMMBridge: XCFramework → GitHub Release asset → SPM (CLAUDE.md §8) ------
//
// Two distribution channels run from this module, and they don't overlap:
//   1. Maven Central (`mdns.publish`) — Android AAR, the jvm jar,
//      `kotlinMultiplatform` metadata, and per-target klibs.
//   2. GitHub Releases (this block) — the SKIE-enhanced
//      `MdnsKit.xcframework` zip for pure-Swift consumers, referenced from
//      the root /Package.swift by URL + checksum.
//
// Publishing is CI-only: the `kmmBridgePublish` umbrella task is only
// registered when `-PENABLE_PUBLISHING=true` is passed, and the upload reads the
// `GITHUB_REPO` / `GITHUB_PUBLISH_TOKEN` Gradle properties —
// .github/workflows/release.yml supplies all three. Local builds skip the
// publish wiring entirely; `spmDevBuild` (always registered) is the local-dev
// entry point — see mise task `spm:dev`.
gitHubReleaseArtifacts(releasString = "v${project.version}")

// The XCFramework's Swift module name: the `mdns.frameworkName` pin in this
// module's gradle.properties — the same value the convention plugin gives each
// framework binary's baseName, so the two can never drift. If they disagreed, the
// generated Package.swift would reference a binary that doesn't exist.
val xcframeworkBaseName = findProperty("mdns.frameworkName") as String

kmmbridge {
    frameworkName.set(xcframeworkBaseName)

    // `swiftToolVersion = "6.0"` because the platform constants `.iOS(.v18)` and
    // `.macOS(.v15)` need PackageDescription 6.0; KMMBridge defaults to 5.3,
    // which can't compile them. The floors match gradle/libs.versions.toml
    // (ios-deployment-target = 18.0, macos-deployment-target = 15.0); they're
    // spelled "18"/"15" here because KMMBridge emits `.iOS(.v$value)` verbatim —
    // "18.0" would produce the non-existent constant `.v18.0`.
    spm(swiftToolVersion = "6.0") {
        iOS { v("18") }
        macOS { v("15") }
    }
}

mavenPublishing {
    pom {
        name.set("mDNS")
        description.set(
            "A Kotlin Multiplatform mDNS / DNS-SD service browser for iOS, macOS, Android, and JVM: " +
                "dns_sd on Apple, NsdManager on Android, and a built-in RFC 6762 querier on the JVM.",
        )
    }
}
