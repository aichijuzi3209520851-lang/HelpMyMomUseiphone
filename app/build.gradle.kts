import java.util.Properties
import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lcw.assist"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.lcw.assist"
        minSdk = 24
        targetSdk = 37
        versionCode = 11
        versionName = "2.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 正式签名：读取工程根目录的 keystore.properties（该文件和 keystore/ 都不入库）。
    // Release 缺少配置时明确失败；Debug 仍允许调试证书。
    signingConfigs {
        create("release") {
            val f = rootProject.file("keystore.properties")
            if (f.exists()) {
                val p = Properties().apply { f.inputStream().use { load(it) } }
                storeFile = rootProject.file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // 注意：不要开 optimization。模板里按包名优化 kotlin.** 之后，
            // okhttp 在 release 包里一启动就抛 IllegalAccessError（kotlin.text.f is inaccessible）。
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // 调试包复用正式证书。否则 debug 包（~/.android/debug.keystore，CN=Android Debug）
            // 与设备上已安装的 release 包（keystore/assist.jks，CN=Remote Assist）签名不同，
            // 覆盖安装报 INSTALL_FAILED_UPDATE_INCOMPATIBLE，只能先卸载、应用数据全丢。
            signingConfig = if (rootProject.file("keystore.properties").exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.okhttp)
    implementation("io.github.webrtc-sdk:android:144.7559.15")
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
val releaseSigningFile = rootProject.file("keystore.properties")
val releaseKeyRoot = rootProject.projectDir
val requireReleaseSigning = tasks.register("requireReleaseSigning") {
    val signingFile = releaseSigningFile
    val keyRoot = releaseKeyRoot
    doLast {
        check(signingFile.isFile) { "正式包需要本地 keystore.properties，禁止退回调试签名。" }
        val properties = Properties().apply { signingFile.inputStream().use { load(it) } }
        check(listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { !properties.getProperty(it).isNullOrBlank() }) { "正式签名配置不完整。" }
        check(File(keyRoot, properties.getProperty("storeFile")).isFile) { "正式签名私钥文件不存在。" }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(requireReleaseSigning) }
