plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.auratv.os"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.auratv.os"
        minSdk = 24
        targetSdk = 34
        val verCode = (project.findProperty("APP_VERSION_CODE") as String?)?.toIntOrNull() ?: 1
        val ghRepo = (project.findProperty("GITHUB_REPO") as String?) ?: ""
        val url = (project.findProperty("DEFAULT_REMOTE_URL") as String?) ?: ""
        versionCode = verCode
        versionName = "1.$verCode"
        buildConfigField("String", "DEFAULT_REMOTE_URL", "\"$url\"")
        buildConfigField("String", "GITHUB_REPO", "\"$ghRepo\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
}