import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.floorsbridge.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.floorsbridge.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
    }
}

val verifySamsungSdkAar by tasks.registering {
    group = "verification"
    description = "Checks that the Samsung Health Data SDK .aar is present in app/libs/ when SamsungFloorsSourceImpl is present."
    doLast {
        val samsungImpl = file("src/main/kotlin/com/floorsbridge/app/data/SamsungFloorsSourceImpl.kt")
        val aars = fileTree("libs") { include("*.aar") }.files
        if (samsungImpl.exists() && aars.isEmpty()) {
            throw GradleException(
                "Missing Samsung Health Data SDK .aar in app/libs/.\n" +
                    "Download the Samsung Health Data SDK from https://developer.samsung.com/health " +
                    "and place the .aar file (e.g., samsung-health-data-api-1.1.0.aar or health-data-api-1.0.0.aar) into app/libs/."
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn(verifySamsungSdkAar)
}

dependencies {
    implementation(project(":core"))
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation(libs.gson)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.health.connect.client)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
