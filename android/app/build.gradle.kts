plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.wxgate.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.wxgate.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 100
        versionName = "7.36"
    }

    val upgradeKeystore = providers.environmentVariable("WXAI_SIGNING_STORE").orNull
    if (upgradeKeystore != null) {
        signingConfigs.getByName("debug").apply {
            storeFile = file(upgradeKeystore)
            storePassword = providers.environmentVariable("WXAI_SIGNING_STORE_PASSWORD").orElse("android").get()
            keyAlias = providers.environmentVariable("WXAI_SIGNING_KEY_ALIAS").orElse("androiddebugkey").get()
            keyPassword = providers.environmentVariable("WXAI_SIGNING_KEY_PASSWORD").orElse("android").get()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Personal build: signed with the debug key so it installs without a keystore.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module")
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("com.google.android.material:material:1.12.0")

    // 寰俊 8.x 灞忚斀浜嗘棤闅滅鑺傜偣锛屽彧鑳介潬銆屾埅灞?+ 鍧愭爣鎿嶄綔銆嶃€?
    // 璺ㄧ敤鎴凤紙鍒嗚韩锛夋墽琛?shell 闈犲唴缃?adb 瀹㈡埛绔紙libadb + 鏃犵嚎璋冭瘯閰嶅锛夛紝涓嶅啀闇€瑕?Shizuku銆?
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    // Android 16 鐨勭郴缁?Conscrypt 涓嶅啀鏆撮湶 exportKeyingMaterial锛堥厤瀵硅鐢?TLS exporter锛夛紝
    // 鑷甫涓€浠藉叕鍏?Conscrypt锛宭ibadb 妫€娴嬪埌瀹冧細鐢ㄨ繖鏉¤矾寰勩€?
    implementation("org.conscrypt:conscrypt-android:2.5.2")
    // 绂荤嚎涓枃 OCR锛屼笉鑱旂綉銆佷笉鑺?token
    implementation("com.google.mlkit:text-recognition-chinese:16.0.0")
}
