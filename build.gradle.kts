plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
}

// 版本号只在这里改，build-local.sh 里同步一份
tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}