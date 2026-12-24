import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 正式包的签名信息放在「签名密钥」文件夹,升级安装必须用同一把钥匙
val keys = Properties().apply { val f = rootProject.file("签名密钥/signing.properties"); if (f.exists()) f.inputStream().use { load(it) } }

android {
    namespace = "app.dengxia.reader"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.dengxia.reader"
        minSdk = 26
        targetSdk = 29          // 保持 29:安卓 10 以上仍能直接读 U 盘里的文件
        versionCode = 4
        versionName = "1.0.1"
    }
    signingConfigs {
        if (keys.containsKey("storePassword")) create("release") {
            storeFile = rootProject.file("签名密钥/dengxia.jks")
            storePassword = keys.getProperty("storePassword"); keyAlias = "dengxia"; keyPassword = keys.getProperty("storePassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true; isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { buildConfig = true }
    androidResources { noCompress += listOf("ttf", "epub") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    packaging { resources.excludes += setOf("META-INF/*.version", "META-INF/*.kotlin_module", "kotlin/**", "DebugProbesKt.bin") }
    lint { checkReleaseBuilds = false; abortOnError = false }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }

dependencies {
    implementation(project(":core"))
    implementation("com.google.zxing:core:3.5.4")
}
