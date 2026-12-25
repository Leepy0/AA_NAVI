import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val versionProps = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
val appVersionName: String = versionProps.getProperty("versionName").trim()

// 0.1.0 -> 100, 1.2.3 -> 10203. scripts/release_manifest.py, Updater.codeOf와 같은 규칙.
val appVersionCode: Int = appVersionName.split(".").map { it.toInt() }.let { (major, minor, patch) ->
    require(minor < 100 && patch < 100) { "minor/patch must be < 100: $appVersionName" }
    major * 10000 + minor * 100 + patch
}

// 서명 키는 저장소에 두지 않는다. CI는 GitHub Secrets에서, 로컬은 환경변수로 받는다.
// 키가 없으면 디버그 키로 서명하며, 그 APK는 정식 설치본을 업데이트할 수 없다.
val releaseKeystore: String? = System.getenv("AA_NAVI_KEYSTORE")?.takeIf { it.isNotBlank() && file(it).exists() }
val releaseKeyPassword: String? = System.getenv("AA_NAVI_KEYSTORE_PASSWORD")

android {
    namespace = "com.leepy0.aanavi"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.leepy0.aanavi"
        minSdk = 29
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        // 지도 라이브러리의 네이티브 코드가 커서 휴대폰이 쓰는 64비트 ARM만 넣는다. 에뮬레이터에서 볼 때는 -PemulatorAbi로 더한다.
        ndk { abiFilters += listOf("arm64-v8a") + if (providers.gradleProperty("emulatorAbi").isPresent) listOf("x86_64") else emptyList() }
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = releaseKeyPassword
                keyAlias = "aanavi"
                keyPassword = releaseKeyPassword
                storeType = "pkcs12"
            }
        }
    }

    // github: GitHub Releases APK(자체 업데이트 포함). play: Google Play AAB(Play 인앱 업데이트, 설치 권한 없음).
    flavorDimensions += "store"
    productFlavors {
        create("github") { dimension = "store" }
        create("play") { dimension = "store" }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
    }

    // 화면을 휴대폰 없이 그려 본다 (ScreenshotTest).
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.maxHeapSize = "3g"
                it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.car.app)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.maplibre)
    "playImplementation"(libs.play.app.update)
    // Play 라이브러리가 끌고 오는 옛 Fragment는 업데이트 창 결과를 받는 방식과 맞지 않는다(lint 오류).
    "playImplementation"(libs.androidx.fragment)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.car.app.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
