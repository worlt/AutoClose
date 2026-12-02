/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

plugins { id("com.android.application") }

android {
    namespace = "com.autoclose.timer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.autoclose.timer"
        minSdk = 26
        targetSdk = 35
        // The first signed release is newer than the earlier 1.0.0 debug build.
        versionCode = 3
        versionName = "1.0.2"
        testInstrumentationRunner = "android.test.runner.AndroidJUnitRunner"

        val githubOwner = providers.gradleProperty("githubOwner").orElse("worlt").get()
        val githubRepository = providers.gradleProperty("githubRepository").orElse("AutoClose").get()
        buildConfigField("String", "GITHUB_OWNER", "\"${githubOwner.escapeBuildConfig()}\"")
        buildConfigField("String", "GITHUB_REPOSITORY", "\"${githubRepository.escapeBuildConfig()}\"")
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    val releaseStoreFile = providers.gradleProperty("releaseStoreFile").orNull
        ?: System.getenv("AUTOCLOSE_RELEASE_STORE_FILE")
    val releaseStorePassword = providers.gradleProperty("releaseStorePassword").orNull
        ?: System.getenv("AUTOCLOSE_RELEASE_STORE_PASSWORD")
    val releaseKeyAlias = providers.gradleProperty("releaseKeyAlias").orNull
        ?: System.getenv("AUTOCLOSE_RELEASE_KEY_ALIAS")
    val releaseKeyPassword = providers.gradleProperty("releaseKeyPassword").orNull
        ?: System.getenv("AUTOCLOSE_RELEASE_KEY_PASSWORD")
    val hasReleaseSigning = !releaseStoreFile.isNullOrBlank()
        && !releaseStorePassword.isNullOrBlank()
        && !releaseKeyAlias.isNullOrBlank()
        && !releaseKeyPassword.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword

                // Keep the APK installable by the widest range of Android verifiers.
                // v1 is legacy compatibility; v2/v3 provide stronger modern verification.
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        getByName("release") {
            // Keep shrinking off until the Shizuku binder/service flow has release-specific
            // keep rules and has been exercised on-device.
            isMinifyEnabled = false
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}

fun String.escapeBuildConfig(): String = replace("\\", "\\\\").replace("\"", "\\\"")
