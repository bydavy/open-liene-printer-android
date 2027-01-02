import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.execution.TaskExecutionGraph
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
    id("io.gitlab.arturbosch.detekt")
}

val appVersionName = (findProperty("appVersionName") as String?) ?: "0.4.0"
val versionMatch = Regex("""^(\d+)\.(\d+)\.(\d+)$""").matchEntire(appVersionName)
    ?: error("appVersionName must be MAJOR.MINOR.PATCH (e.g. 0.4.0); got '$appVersionName'")
val major = versionMatch.groupValues[1].toInt()
val minor = versionMatch.groupValues[2].toInt()
val patch = versionMatch.groupValues[3].toInt()
require(minor in 0..99 && patch in 0..99) {
    "appVersionName minor and patch must be 0..99 so versionCode stays monotonic: $appVersionName"
}
val derivedVersionCode = major * 10_000 + minor * 100 + patch
val versionCodeOverride = (findProperty("appVersionCode") as String?)?.let {
    it.toIntOrNull() ?: error("appVersionCode must be an integer; got '$it'")
}
val appVersionCode = versionCodeOverride ?: derivedVersionCode
require(appVersionCode in 1..2_100_000_000) {
    "appVersionCode must be between 1 and 2100000000; got $appVersionCode"
}

val signingVariables = listOf(
    "LIENE_KEYSTORE_PATH",
    "LIENE_KEYSTORE_PASSWORD",
    "LIENE_KEY_ALIAS",
    "LIENE_KEY_PASSWORD",
)
val signingEnv = signingVariables.associateWith { System.getenv(it)?.takeIf(String::isNotBlank) }
val keystoreFile = signingEnv["LIENE_KEYSTORE_PATH"]?.let { file(it) }
val signingIssue = when {
    signingEnv.values.any { it == null } ->
        "missing environment variables: " +
            signingVariables.filter { signingEnv[it] == null }.joinToString()
    keystoreFile?.isFile != true ->
        "keystore file not found at ${signingEnv["LIENE_KEYSTORE_PATH"]}"
    else -> null
}
val signingConfigured = signingIssue == null

android {
    namespace = "io.github.bydavy.openliene"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "io.github.bydavy.openliene"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Created only when every LIENE_* value is present. The task-graph
        // guard below refuses to package a release artifact otherwise.
        if (signingConfigured) {
            create("release") {
                storeFile = keystoreFile
                storePassword = signingEnv["LIENE_KEYSTORE_PASSWORD"]
                keyAlias = signingEnv["LIENE_KEY_ALIAS"]
                keyPassword = signingEnv["LIENE_KEY_PASSWORD"]
            }
        }
    }

    buildTypes {
        release {
            // R8 removes unused code and shrinks resources. Obfuscation stays
            // off (see proguard-rules.pro) so tester diagnostics remain readable.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Deliberately no debug fallback: a release artifact must never be
            // debug-signed. This is null when signing is not configured; the
            // guard below fails the build instead of producing a bundle Play
            // would reject.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // BuildConfig.VERSION_NAME goes into the diagnostics export.
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.systemProperty("robolectric.pixelCopyRenderMode", "hardware") }
        }
    }
}

kotlin {
    // Compile and test with JDK 17 no matter which JVM Gradle started on;
    // the foojay resolver provisions a JDK 17 when none is installed.
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Keep release artifacts from silently falling back to a debug signature.
// Covers assembleRelease, bundleRelease, and the packaging/signing tasks they
// depend on.
val releasePackagingTasks = setOf(
    "assembleRelease",
    "bundleRelease",
    "packageRelease",
    "packageReleaseBundle",
    "signReleaseBundle",
)
gradle.taskGraph.whenReady(object : Action<TaskExecutionGraph> {
    override fun execute(graph: TaskExecutionGraph) {
        val buildsReleaseArtifact = graph.allTasks.any { it.name in releasePackagingTasks }
        if (buildsReleaseArtifact && !signingConfigured) {
            throw GradleException(
                "Refusing to build a release artifact without signing. $signingIssue. " +
                    "Set LIENE_KEYSTORE_PATH, LIENE_KEYSTORE_PASSWORD, LIENE_KEY_ALIAS and " +
                    "LIENE_KEY_PASSWORD (see README.md#releasing).",
            )
        }
    }
})

roborazzi {
    outputDir.set(layout.projectDirectory.dir("src/test/screenshots"))
}

// Default detekt rules plus the ktlint-based formatting ruleset. The
// baseline records the findings that exist today so CI only fails on new
// ones; regenerate with :app:detektBaseline after intentional cleanups.
detekt {
    buildUponDefaultConfig = true
    config.from(file("config/detekt.yml"))
    baseline = file("config/detekt-baseline.xml")
}

// One command that mirrors the CI gate (see docs/ci.md).
tasks.register("verify") {
    group = "verification"
    description = "Unit tests, screenshot goldens, lint, and detekt — the full CI gate."
    dependsOn("testDebugUnitTest", "verifyRoborazziDebug", "lintDebug", "detekt")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.84.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.84.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")

    detektPlugins("io.gitlab.arturbosch.detekt:detekt-formatting:1.23.8")
}
