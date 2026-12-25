plugins {
    id("com.android.application") // includes Kotlin support
}

android {
    namespace = "fr.brytonfit"
    compileSdk = 36
    defaultConfig {
        applicationId = "fr.brytonfit"
        minSdk = 33
        targetSdk = 36
        versionCode = 6
        versionName = "0.5.0"
    }
    buildTypes {
        release {
            // Personal use only: same key as the debug build, so either one updates the other.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
