import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

// The keystore stays outside the repository. Android accepts an update only
// when it is signed with the same key as the installed app.
val keystore = providers.environmentVariable("FAMILIENARCHIV_KEYSTORE")

android {
    namespace = "io.github.davidvornholt.familienarchiv"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "io.github.davidvornholt.familienarchiv"
        minSdk = 30
        targetSdk = 37
        versionCode = 8
        versionName = "1.4"
    }

    signingConfigs {
        if (keystore.isPresent) {
            create("release") {
                storeFile = file(keystore.get())
                storePassword = providers.environmentVariable("FAMILIENARCHIV_KEYSTORE_PASSWORD").get()
                keyAlias = "familienarchiv"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += listOf("webp", "ttf")
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        lintConfig = file("lint.xml")
        // lintDebug already checks everything.
        checkReleaseBuilds = false
    }
}

androidComponents {
    // There are only unit tests, so lint needn't look at an empty test app.
    beforeVariants { it.androidTest.enable = false }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.core.ktx)
    implementation(libs.media3.exoplayer)
    testImplementation(libs.junit)
}
