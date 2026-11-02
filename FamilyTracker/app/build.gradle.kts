import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}

// applicationId google-services.json se automatically uthaya jata hai
val gsFile = file("google-services.json")
val appPkg: String = if (gsFile.exists()) {
    val j = JsonSlurper().parse(gsFile) as Map<*, *>
    val client = (j["client"] as List<*>)[0] as Map<*, *>
    val info = client["client_info"] as Map<*, *>
    (info["android_client_info"] as Map<*, *>)["package_name"] as String
} else "com.familytracker.app"

android {
    namespace = "com.familytracker.app"
    compileSdk = 34

    defaultConfig {
        applicationId = appPkg
        minSdk = 26
        targetSdk = 29   // Android 10 phones ke liye; background rules simple rehte hain
        versionCode = 1
        versionName = "1.0"
    }

    // Fixed keystore: har build same signature => APK update bina uninstall ke
    val ks = file("debug.keystore")
    signingConfigs {
        if (ks.exists()) {
            getByName("debug") {
                storeFile = ks
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-database-ktx")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("org.osmdroid:osmdroid-android:6.1.18")
}
