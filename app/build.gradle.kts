import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.HostTestBuilder
import java.security.KeyStore
import java.security.PrivateKey

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Keep release-only receiver hardening in the generated build overlay.
// Android still delivers system broadcasts and widget updates to non-exported receivers.
abstract class GenerateReleaseManifest : DefaultTask() {
    @get:OutputFile
    abstract val manifestFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val receivers = listOf(
            ".platform.PlatformClockReceiver",
            ".night.BootReceiver",
            ".night.AlarmChangedReceiver",
            ".widget.QuickControlsReceiver",
            ".widget.SingleActionReceiver",
        ).joinToString("\n") {
            "        <receiver android:name=\"$it\" android:exported=\"false\" tools:replace=\"android:exported\" />"
        }
        manifestFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText("""
                |<?xml version="1.0" encoding="utf-8"?>
                |<manifest xmlns:android="http://schemas.android.com/apk/res/android"
                |    xmlns:tools="http://schemas.android.com/tools">
                |    <application>
                |$receivers
                |    </application>
                |</manifest>
                |
            """.trimMargin())
        }
    }
}

// Feed the final application declarations to Robolectric, including variant security overlays.
// A copy of the already-merged artifact avoids replaying source-only tools:node removal directives.
abstract class CopyUnitTestManifest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val applicationManifest: RegularFileProperty
    @get:OutputFile
    abstract val manifestFile: RegularFileProperty
    @TaskAction fun copyManifest() {
        manifestFile.get().asFile.apply {
            parentFile.mkdirs()
            // AGP supplies the test namespace. Classes in the merged artifact are already qualified.
            writeText(applicationManifest.get().asFile.readText()
                .replaceFirst(Regex("""\s+package="[^"]*""""), ""))
        }
    }
}

android {
    namespace = "io.github.willzy12h.nocturne"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "io.github.willzy12h.nocturne"
        minSdk = 31
        targetSdk = 36
        // Release builds get these from the tag (see .github/workflows/build.yml).
        versionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("versionName") as String?) ?: "0.1.0"
    }

    // A missing key produces an unsigned release for local inspection. Partial or invalid
    // configuration fails rather than silently changing the signing identity.
    val signingKeys = listOf("NOCTURNE_KEYSTORE", "NOCTURNE_KEYSTORE_PASSWORD", "NOCTURNE_KEY_ALIAS", "NOCTURNE_KEY_PASSWORD")
    val signingValues = signingKeys.associateWith { System.getenv(it)?.takeIf(String::isNotBlank) }
    val signingRequested = signingValues.values.any { it != null }
    if (signingRequested && signingValues.values.any { it == null }) {
        throw GradleException("Nocturne release signing: requires all NOCTURNE_KEYSTORE, NOCTURNE_KEYSTORE_PASSWORD, NOCTURNE_KEY_ALIAS and NOCTURNE_KEY_PASSWORD values")
    }
    val releaseKeystore = signingValues.getValue("NOCTURNE_KEYSTORE")?.let(::file)
    if (releaseKeystore != null && !releaseKeystore.isFile) {
        throw GradleException("Nocturne release signing: configured keystore is not a file")
    }
    // Validate every configured credential before any build, including lightweight CI probes.
    // Never print passwords or fall back to another key when a supplied identity is invalid.
    val releaseStoreType = releaseKeystore?.let { keystoreFile ->
        try {
            val store = KeyStore.getInstance(keystoreFile, signingValues.getValue("NOCTURNE_KEYSTORE_PASSWORD")!!.toCharArray())
            val alias = signingValues.getValue("NOCTURNE_KEY_ALIAS")!!
            val key = store.getKey(alias, signingValues.getValue("NOCTURNE_KEY_PASSWORD")!!.toCharArray())
            check(key is PrivateKey && !store.getCertificateChain(alias).isNullOrEmpty())
            store.type
        } catch (_: Exception) {
            throw GradleException("Nocturne release signing: could not load the private key; check the keystore, store password, alias and key password")
        }
    }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storeType = releaseStoreType
                storePassword = signingValues.getValue("NOCTURNE_KEYSTORE_PASSWORD")
                keyAlias = signingValues.getValue("NOCTURNE_KEY_ALIAS")
                keyPassword = signingValues.getValue("NOCTURNE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            if (releaseKeystore == null) println("Nocturne release signing is not configured; assembleRelease will produce an unsigned APK")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric downloads its Android image; Maven Central rate-limits busy machines, so use Google's mirror.
        unitTests.all {
            // Three test JVMs at a time, each replaced after ten classes: the suite runs in about a third of the
            // time, and background work one class leaves behind cannot reach more than the few classes after it.
            it.maxParallelForks = 3
            it.forkEvery = 10
            // Screenshot captures write images Gradle doesn't track, so a capture run is never up to date or cached.
            val screenshotTag = providers.environmentVariable("SCREENSHOT_TAG").orElse("")
            it.inputs.property("screenshotTag", screenshotTag)
            it.outputs.doNotCacheIf("SCREENSHOT_TAG captures write untracked files") { screenshotTag.get().isNotBlank() }
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            // Respect Android's requested dialog/window size. Robolectric's compatibility default
            // ignores it and loops when a text-field dialog is measured above 320 dp (#8460).
            it.systemProperty("robolectric.windowManager.useRequestedSize", "true")
            it.systemProperty("nocturne.serializationFixtures", rootProject.file(".github/workflows/release-serialization-fixtures.json").absolutePath)
            // Files the tests read by path, so a cached test result is never reused after one changes.
            it.inputs.file(rootProject.file(".github/workflows/release-serialization-fixtures.json"))
                .withPropertyName("serializationFixtures").withPathSensitivity(PathSensitivity.RELATIVE)
            it.inputs.dir(rootProject.file("docs/licences")).withPropertyName("licences").withPathSensitivity(PathSensitivity.RELATIVE)
            it.inputs.file(file("src/main/AndroidManifest.xml")).withPropertyName("sourceManifest").withPathSensitivity(PathSensitivity.RELATIVE)
        }
    }
    // This harness is test-only and cannot become an R8 root in the application APK.
    sourceSets.getByName("testRelease").java.srcDir(rootProject.file(".github/workflows/release-serialization"))
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

androidComponents {
    onVariants { variant ->
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.let { unitTest ->
            val manifest = tasks.register<CopyUnitTestManifest>("copy${variant.name.replaceFirstChar { it.uppercase() }}UnitTestManifest") {
                applicationManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            }
            unitTest.sources.manifests.addGeneratedManifestFile(manifest, CopyUnitTestManifest::manifestFile)
        }
    }
    onVariants(selector().withBuildType("release")) { variant ->
        val overlay = tasks.register<GenerateReleaseManifest>("generateReleaseSecurityManifest")
        variant.sources.manifests.addGeneratedManifestFile(overlay, GenerateReleaseManifest::manifestFile)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.health.connect)
    constraints {
        implementation("com.google.guava:guava:33.8.0-android") {
            because("Health Connect resolves an older Guava with published security advisories")
        }
    }
    implementation(libs.coroutines.android)
    implementation(libs.core.ktx)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)

    testImplementation(libs.junit4)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
