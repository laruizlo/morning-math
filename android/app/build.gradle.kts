plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.laruizlo.morningmath"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.laruizlo.morningmath"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
    }

    // An update installs over the app only if it is signed with the same key.
    // Give the key in ~/.gradle/gradle.properties; without it the release APK is unsigned.
    val keystore = providers.gradleProperty("morningMathKeystore").orNull
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = providers.gradleProperty("morningMathPassword").get()
            keyAlias = "morning-math"
            keyPassword = storePassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation("org.snakeyaml:snakeyaml-engine:3.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
