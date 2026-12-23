import java.security.MessageDigest
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Dùng chung endpoint với app Flutter (../Novel_Persona/app/.env) để so trên cùng dữ liệu.
val env = rootProject.file("../Novel_Persona/app/.env").takeIf { it.exists() }?.readLines()
    ?.mapNotNull { line -> line.split("=", limit = 2).takeIf { !line.startsWith("#") && it.size == 2 } }
    ?.associate { (k, v) -> k.trim() to v.trim() }
    .orEmpty()
// Bản phát hành trỏ endpoint public: supabase.url=https://... trong local.properties
val supabaseUrl = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}.getProperty("supabase.url") ?: System.getenv("SUPABASE_URL") ?: env["SUPABASE_URL"].orEmpty()
// CI (release.yml) lấy từ GitHub Secrets; máy dev đọc .env của Flutter
val anonKey = System.getenv("SUPABASE_ANON_KEY") ?: env["SUPABASE_ANON_KEY"].orEmpty()
// Endpoint động (tuỳ chọn): file cấu hình từ xa + danh sách host cho phép; để trống = chỉ dùng SUPABASE_URL
val endpointConfigUrl = System.getenv("ENDPOINT_CONFIG_URL") ?: env["ENDPOINT_CONFIG_URL"].orEmpty()
val endpointAllowedHosts = System.getenv("ENDPOINT_ALLOWED_HOSTS") ?: env["ENDPOINT_ALLOWED_HOSTS"].orEmpty()
// Ký phát hành: CI giải keystore từ secret ra file rồi đặt ANDROID_KEYSTORE_FILE/ANDROID_KEYSTORE_PASSWORD (alias "upload")
val keystoreFile: String? = System.getenv("ANDROID_KEYSTORE_FILE")
// Giọng Việt offline (OfflineVoice.kt): sherpa-onnx không có trên Maven → tải AAR một lần vào app/libs (đã gitignore).
// Ghim 1.13.8: bản 2.0 bỏ espeak-ng, giọng Piper tiếng Việt không còn tự phát âm.
val sherpaAar = file("libs/sherpa-onnx-static-link-onnxruntime-1.13.8.aar")
if (!sherpaAar.exists()) {
    sherpaAar.parentFile.mkdirs()
    // Tải ra file tạm rồi mới đổi tên: đứt mạng giữa chừng không để lại AAR cụt. Mã băm khớp digest GitHub công bố.
    val part = file("${sherpaAar.path}.part")
    uri("https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/${sherpaAar.name}").toURL().openStream()
        .use { i -> part.outputStream().use { i.copyTo(it) } }
    val sha = MessageDigest.getInstance("SHA-256").digest(part.readBytes()).joinToString("") { "%02x".format(it) }
    check(sha == "b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471") { "AAR sherpa-onnx sai mã băm: $sha" }
    check(part.renameTo(sherpaAar)) { "Không đổi tên được $part" }
}

android {
    namespace = "com.thanhnb.novelnative"
    compileSdk { version = release(37) { minorApiLevel = 1 } } // Compose 1.13 đòi biên dịch trên 37.1

    defaultConfig {
        applicationId = "com.thanhnb.novelnative"
        minSdk = 26
        targetSdk = 36
        // CI truyền -PversionName từ tag, -PversionCode từ số lần chạy
        versionCode = (findProperty("versionCode") as String?)?.toInt() ?: 2
        versionName = findProperty("versionName") as String? ?: "0.2.0"
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$anonKey\"")
        buildConfigField("String", "ENDPOINT_CONFIG_URL", "\"$endpointConfigUrl\"")
        buildConfigField("String", "ENDPOINT_ALLOWED_HOSTS", "\"$endpointAllowedHosts\"")
        manifestPlaceholders["cleartext"] = supabaseUrl.startsWith("http://") // bản phát hành dùng https → tắt
        buildConfigField("boolean", "DEMO", "false") // truyện mẫu cho đo/baseline profile (Demo.kt)
    }

    signingConfigs {
        create("upload") {
            keystoreFile?.let { storeFile = file(it) }
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = "upload"
            keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // bỏ x86 (chỉ máy ảo) → APK nhẹ ~25 MB
            // Máy dev: ký debug để thử bản R8; CI phát hành: keystore thật (cập nhật cài đè cần cùng chữ ký)
            signingConfig = signingConfigs.getByName(if (keystoreFile != null) "upload" else "debug")
        }
        debug { buildConfigField("boolean", "DEMO", "true") }
        // Đo hiệu năng (baselineprofile/Bench.kt): như release (R8, không debuggable) nhưng ký debug, profileable, có truyện mẫu
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "DEMO", "true")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Nén .so trong APK (mặc định để nguyên ~40 MB); đổi lại cài xong giải nén ra đĩa
    packaging { jniLibs.useLegacyPackaging = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("dev.chrisbanes.haze:haze-glass:2.1.0") // tiêu đề trang (kéo theo haze)
    implementation("dev.chrisbanes.haze:haze-blur:2.1.0") // dock kính mờ: haze-glass không vẽ trên máy thật 15/12
    implementation("io.coil-kt.coil3:coil-compose:3.1.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.1.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2") // 5.x: thử song song nhiều IP khi bắt tay (fastFallback) — mạng rớt gói đỡ khựng 1s
    implementation(files(sherpaAar))
    testImplementation("junit:junit:4.13.2")
}
