plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.2.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.0"
}

listOf("debug", "release").forEach {
    check(file("libs/weartak-plugin-sdk-$it.aar").exists()) {
        "WearTAK plugin SDK missing: app/libs/weartak-plugin-sdk-$it.aar. Run scripts/fetch-sdk (see README)."
    }
}

val devVersionCodeInput = providers.gradleProperty("weartakDevVersionCode").orNull
val devVersionCode = devVersionCodeInput?.toIntOrNull()

android {
    namespace = "com.weartak.plugin.lace"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.weartak.plugin.lace"
        minSdk = 30
        targetSdk = 34
        // Same scheme as WearTAK (WEARTAK-239): CI builds get a unique, increasing versionCode
        // per GitLab pipeline so MDMs such as Knox Manage accept each upload, and a versionName
        // that identifies the pipeline and commit. Bump the base for each official vX.Y.Z[.B] tag.
        val baseVersionCode = 590
        val baseVersionName = "5.9.0"
        val ciPipelineIid = System.getenv("CI_PIPELINE_IID")?.toIntOrNull()
        if (ciPipelineIid != null) {
            if (ciPipelineIid !in 0..9999) {
                throw GradleException("CI_PIPELINE_IID $ciPipelineIid exceeds the versionCode pipeline range (0-9999).")
            }
            val sha = System.getenv("CI_COMMIT_SHORT_SHA") ?: "local"
            versionCode = baseVersionCode * 10000 + ciPipelineIid
            versionName = "$baseVersionName-p$ciPipelineIid+$sha"
        } else {
            versionCode = baseVersionCode
            versionName = baseVersionName
        }
        base.archivesName.set("LACE-$baseVersionName-$versionCode")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["pluginBindPermission"] = "com.weartak.plugin.permission.BIND_PLUGIN"
        buildConfigField("String", "PLUGIN_DISPLAY_NAME", "\"LACE\"")
        buildConfigField("String", "DEV_HOST_PACKAGE", "\"\"")
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
        }
        create("dev") {
            initWith(getByName("release"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            matchingFallbacks += "release"
            signingConfig = null
            manifestPlaceholders["pluginBindPermission"] = "com.weartak.wearos.dev.permission.BIND_PLUGIN"
            buildConfigField("String", "PLUGIN_DISPLAY_NAME", "\"LACE Dev\"")
            buildConfigField("String", "DEV_HOST_PACKAGE", "\"com.weartak.wearos.dev\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Robolectric fetches its android-all jars from inside the test JVM, bypassing
            // Gradle's repositories, and Maven Central rate-limits the CI runners (HTTP 429).
            if (gradle.extra.has("takArtifactoryUrl")) {
                test.systemProperty("robolectric.dependency.repo.id", "takArtifactory")
                test.systemProperty("robolectric.dependency.repo.url", gradle.extra["takArtifactoryUrl"]!!)
                test.systemProperty("robolectric.dependency.repo.username", gradle.extra["takArtifactoryUser"]!!)
                test.systemProperty("robolectric.dependency.repo.password", gradle.extra["takArtifactoryPassword"]!!)
            }
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("dev")) { variant ->
        if (devVersionCode != null && devVersionCode in 591..2_100_000_000) {
            variant.outputs.forEach { it.versionCode.set(devVersionCode) }
        }
    }
}

val verifyDevVersionCode = tasks.register("verifyDevVersionCode") {
    doLast {
        if (devVersionCode == null || devVersionCode !in 591..2_100_000_000) {
            throw GradleException(
                "Dev builds require -PweartakDevVersionCode=<integer from 591 to 2100000000>. " +
                    "Choose a code greater than every previously published Dev APK."
            )
        }
    }
}
tasks.matching { it.name == "preDevBuild" }.configureEach {
    dependsOn(verifyDevVersionCode)
}

apply(from = rootProject.file("gradle/weartak-sideload-debug.gradle"))
apply(from = rootProject.file("gradle/weartak-sideload-production.gradle"))
apply(from = rootProject.file("gradle/weartak-dev-signing.gradle"))

dependencies {
    debugImplementation(files("libs/weartak-plugin-sdk-debug.aar"))
    releaseImplementation(files("libs/weartak-plugin-sdk-release.aar"))
    add("devImplementation", files("libs/weartak-plugin-sdk-release.aar"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.wear.compose:compose-material:1.4.0")
    implementation("androidx.wear.compose:compose-foundation:1.4.0")
    implementation("androidx.wear:wear-input:1.1.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}
