plugins {
    id("com.android.application")
    kotlin("plugin.compose")
}

val userHome = File(System.getProperty("user.home"))
val releaseStore = userHome.resolve(".android/awgroute/release.p12")
val releasePassword = userHome.resolve(".config/awgroute/release.pass")

android {
    namespace = "io.awgroute"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "io.awgroute"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
    }
    if (releaseStore.isFile && releasePassword.isFile) {
        signingConfigs.create("release") {
            storeFile = releaseStore
            storeType = "PKCS12"
            keyAlias = "awgroute"
            storePassword = releasePassword.readText().trim()
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}

abstract class BuildBackend : Exec() {
    @get:OutputDirectory abstract val destination: DirectoryProperty
}

androidComponents.onVariants { variant ->
    val sdk = androidComponents.sdkComponents.sdkDirectory
    val backend = tasks.register<BuildBackend>("build${variant.name.replaceFirstChar(Char::uppercase)}Backend") {
        inputs.dir(rootProject.file("backend"))
        environment("ANDROID_HOME", sdk.get().asFile)
        commandLine("bash", rootProject.file("backend/build.sh"))
        doFirst { args(destination.get().asFile) }
    }
    variant.sources.jniLibs!!.addGeneratedSourceDirectory(backend, BuildBackend::destination)
}
