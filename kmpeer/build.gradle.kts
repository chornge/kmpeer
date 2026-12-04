import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.vanniktech.mavenPublish)
    alias(libs.plugins.dokka)
}

group = "io.github.chornge"
version = libs.versions.kmpeer.get()

kotlin {
    // The deprecated x64 simulator targets serve Intel hosts.
    iosArm64()
    iosSimulatorArm64()
    iosX64()
    watchosArm64()
    watchosDeviceArm64()
    watchosSimulatorArm64()
    watchosX64()

    android {
        namespace = "io.github.chornge.kmpeer"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        withHostTest {}
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            // api, not implementation: toDataMap() and toPayload() take and return its DataMap.
            api(libs.play.services.wearable)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.androidx.testRunner)
            implementation(libs.androidx.testExt.junit)
        }
    }
}

mavenPublishing {
    publishToMavenCentral()
    // Unsigned only for publishToMavenLocal: Maven Central refuses an unsigned upload.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }

    coordinates(group.toString(), "kmpeer", version.toString())

    pom {
        name = "kmpeer"
        description = "Latest-state sync between a phone app and its watch app, on Wear OS and " +
            "Apple Watch, from one Kotlin API."
        inceptionYear = "2026"
        url = "https://github.com/chornge/kmpeer"
        licenses {
            license {
                name = "The Apache License, Version 2.0"
                url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                distribution = "repo"
            }
        }
        developers {
            developer {
                id = "chornge"
                name = "Christian"
                url = "https://github.com/chornge"
            }
        }
        scm {
            url = "https://github.com/chornge/kmpeer"
            connection = "scm:git:https://github.com/chornge/kmpeer.git"
            developerConnection = "scm:git:ssh://git@github.com/chornge/kmpeer.git"
        }
    }
}
