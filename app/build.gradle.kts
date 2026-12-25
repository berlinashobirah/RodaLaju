plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.rodalaju.rental"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.rodalaju.rental"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            // Ditandatangani dengan kunci debug HANYA agar varian release bisa langsung dipasang
            // untuk menguji kecepatan sebenarnya. Ganti dengan keystore sendiri sebelum dirilis.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        viewBinding = true
    }

    // Layout dikelompokkan per fitur: res/layouts/<fitur>/layout/*.xml
    sourceSets {
        getByName("main") {
            res.srcDirs(
                "src/main/res/layouts/main",
                "src/main/res/layouts/splash",
                "src/main/res/layouts/auth",
                "src/main/res/layouts/home",
                "src/main/res/layouts/cars",
                "src/main/res/layouts/detail",
                "src/main/res/layouts/booking"
            )
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // Muat gambar di luar thread utama + otomatis diperkecil sesuai ukuran ImageView + cache
    implementation("io.coil-kt:coil:2.7.0")

    // QR Code tiket digital (Detail Pesanan)
    implementation("com.google.zxing:core:3.5.3")

    // Navigation Component (nav_graph.xml)
    implementation("androidx.navigation:navigation-fragment-ktx:2.7.7")
    implementation("androidx.navigation:navigation-ui-ktx:2.7.7")

    // Firebase (versi diatur BoM)
    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-storage")

    // Task Firebase -> coroutine (.await()) dan lifecycleScope
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
}
