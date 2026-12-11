plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.chesshint"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.chesshint"
        minSdk = 26
        // targetSdk 28: нужно, чтобы Android разрешал запускать скачанный бинарник Stockfish из папки приложения
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
dependencies {
    implementation("org.apache.commons:commons-compress:1.26.0")
}
