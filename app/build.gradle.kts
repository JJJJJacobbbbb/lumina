plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "com.genui.learn"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.genui.learn"
        minSdk = 26
        targetSdk = 35
        versionCode = 115
        versionName = "2.9.2"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}
dependencies {
    implementation(project(":core-design"))
    implementation(project(":core-data"))
    implementation(project(":core-llm"))
    implementation(project(":core-genui"))
    implementation(project(":feature-chat"))
    implementation(project(":feature-overlay"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
}
