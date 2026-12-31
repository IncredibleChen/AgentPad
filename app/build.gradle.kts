plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.agentpad"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.agentpad"
        minSdk = 27
        targetSdk = 37
        versionCode = 4
        versionName = "0.3.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // MobiInfer 及 ggml/llama 原生库只提供 arm64-v8a
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // 只保留本项目目标设备所需的 HTP 架构变体（v79 = 骁龙 8 Elite / SM8750）。
            // 换到其它骁龙芯片（v73 = 8 Gen 2、v75 = 8 Gen 3、v81/v85 = 更新旗舰）时改 gradle.properties 的
            // agentpad.htpArch，或设为 all 打包全部 5 套变体（APK 约多 5.8 MB）。
            val keepHtp = (project.findProperty("agentpad.htpArch") as? String)?.trim().orEmpty()
            if (keepHtp.isNotEmpty() && !keepHtp.equals("all", ignoreCase = true)) {
                listOf("v73", "v75", "v79", "v81", "v85")
                    .filter { !it.equals(keepHtp, ignoreCase = true) }
                    .forEach { arch ->
                        excludes += "**/libggml-htp-$arch.so"
                        excludes += "**/libggml-htp-img-$arch.so"
                    }
            }
        }
        resources {
            // pdfbox-android 间接引入的 BouncyCastle 携带 8 MB 的后量子算法查表数据（pqc/*.properties），
            // 应用从不使用这些算法；只排除资源文件（不影响类与普通 PDF 加解密）。
            excludes += "org/bouncycastle/**"
        }
    }


    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
            // 个人侧载：使用调试签名，便于直接安装 release（R8 压缩后体积显著小于 debug）
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.pdfbox.android)

    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
}
