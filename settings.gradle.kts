pluginManagement {
    includeBuild("gradle/build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Provisions the JDK toolchains a host lacks: 27 (shared, dev, ui-compose) and 25 (the
    // desktop modules; JetBrains Runtime on Linux).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "couchgoblin"

// Android modules need an Android SDK. Hosts without one (the Windows/Linux desktop test machines) build with
// -Pplezy.android=false or PLEZY_ANDROID=false; shared and ui-compose then drop their Android target too.
val androidEnabled = providers.gradleProperty("plezy.android").orElse(providers.environmentVariable("PLEZY_ANDROID"))
    .map { it.toBoolean() }.getOrElse(true)

// CouchGoblin owns this independently of upstream's Apple version.xcconfig. Its Android code is derived below from
// the semantic version, above every upstream code ever shipped (the largest was 4_160 for an x86_64 split).
val couchGoblinVersion = providers.gradleProperty("couchgoblin.version").getOrElse("0.1.0")
val versionParts = Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(couchGoblinVersion)?.groupValues
    ?: error("couchgoblin.version must be major.minor.patch, not '$couchGoblinVersion'")
val couchGoblinVersionCodeLong = 10_000_000L + versionParts[1].toLong() * 1_000_000L + versionParts[2].toLong() * 1_000L + versionParts[3].toLong()
require(couchGoblinVersionCodeLong <= Int.MAX_VALUE - 4_000L) { "couchgoblin.version is too large for Android versionCode offsets" }
val couchGoblinVersionCode = couchGoblinVersionCodeLong.toInt()

// Provider-backed values keep configuration-cache inputs explicit. A source archive without .git identifies itself as
// unknown rather than requiring Git; CI can supply SOURCE_DATE_EPOCH for reproducible UTC dates.
val gitCommit = if (layout.rootDirectory.dir(".git").asFile.exists()) {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD"); isIgnoreExitValue = true }
        .standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }
} else providers.provider { "unknown" }
val buildDate = providers.gradleProperty("couchgoblin.buildDate")
    .orElse(providers.environmentVariable("SOURCE_DATE_EPOCH").map { epoch ->
        runCatching { java.time.Instant.ofEpochSecond(epoch.toLong()).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString() }.getOrElse { "unknown" }
    })
    .orElse(providers.provider { java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString() })

// Where the Android and desktop builds are distributed (the shared BuildFlavor): store for Google Play and the
// Microsoft Store, amazon for the Amazon Appstore (Android only), sideloaded (the default) for the GitHub release's
// APKs and desktop packages. Set with -Pplezy.flavor=<name> or PLEZY_FLAVOR=<name>; `plezy.flavor` is the BuildFlavor
// constant's name. The Apple apps take theirs from apple/project.yml's PLEZY_APPLE_FLAVOR
// (another name: Xcode passes its build settings to the Gradle phase's environment).
val flavor = providers.gradleProperty("plezy.flavor").orElse(providers.environmentVariable("PLEZY_FLAVOR"))
    .getOrElse("sideloaded")
check(flavor in setOf("store", "amazon", "sideloaded")) { "plezy.flavor must be store, amazon or sideloaded, not '$flavor'" }

gradle.beforeProject {
    extensions.extraProperties["plezy.android"] = androidEnabled
    extensions.extraProperties["couchgoblin.version"] = couchGoblinVersion
    extensions.extraProperties["couchgoblin.versionCode"] = couchGoblinVersionCode
    extensions.extraProperties["couchgoblin.commit"] = gitCommit.get()
    extensions.extraProperties["couchgoblin.buildDate"] = buildDate.get()
    extensions.extraProperties["plezy.flavor"] = flavor.uppercase()
}

// The Android and desktop modules live in android/ and desktop/ under project names of their own, which name their
// outputs (app-android-debug.apk, ...).
include(":shared", ":dev", ":ui-compose", ":app-desktop")
project(":app-desktop").projectDir = file("desktop/app")
if (androidEnabled) {
    include(":app-android", ":baselineprofile")
    project(":app-android").projectDir = file("android/app")
    project(":baselineprofile").projectDir = file("android/baselineprofile")
}
