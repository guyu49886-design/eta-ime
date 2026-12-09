plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.eta.ime"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.eta.ime"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        // 不打包任何 native 代码
        ndk { abiFilters.clear() }
    }

    signingConfigs {
        create("personal") {
            // keystore/ 已被 .gitignore 排除；本机放好 password.txt 即可
            val ks = rootProject.file("keystore/eta-ime.jks")
            if (ks.exists()) {
                storeFile = ks
                storePassword = rootProject.file("keystore/password.txt")
                    .takeIf { it.exists() }?.readText()?.trim()
                keyAlias = "etaimelab"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false // 依赖少，混淆收益不大；要开就把下面规则补全
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (rootProject.file("keystore/eta-ime.jks").exists()) {
                signingConfig = signingConfigs.getByName("personal")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module", "DebugProbesKt.bin")
    }
}

dependencies {
    // 唯一依赖：Kotlin 标准库。没有 androidx、没有网络库、没有 JSON 库（用系统 org.json）
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.1.0")
}