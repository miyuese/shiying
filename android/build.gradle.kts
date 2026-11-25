buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // AGP 9 内置 Kotlin，默认绑定 KGP 2.2.10。
        // 但 Compose 1.13 与 kotlinx-serialization 1.13 的 stdlib 已经是 2.4.x，
        // 编译器版本低了会读不了它们的 metadata（报 "incompatible version of Kotlin"）。
        // 官方给的解法就是在根构建脚本里把 KGP 提到目标版本。
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
