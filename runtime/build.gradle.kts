plugins { id("com.android.library") }

android {
    namespace = "io.awgroute.runtime"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 30 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":domain"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation(project(":core"))
    implementation(project(":presentation"))
    implementation("androidx.activity:activity-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.1")
}
