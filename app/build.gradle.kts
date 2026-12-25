plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.fbl.ecims"
    compileSdk = 34

    defaultConfig {
        applicationId = "org.fbl.ecims"
        minSdk = 24
        targetSdk = 34
        versionCode = 7
        versionName = "1.4.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    testOptions {
        // 纯 JVM 单元测试不需要 Android 运行时
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.constraintlayout)
    implementation(libs.recyclerview)
    implementation(libs.swiperefreshlayout)
    implementation(libs.gson)
    implementation(libs.zxing.embedded)

    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}

// 源码里含中文，固定 UTF-8，避免 Windows 默认 GBK 导致乱码/编译失败
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}
