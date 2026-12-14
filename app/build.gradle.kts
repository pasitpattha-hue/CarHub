import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
}

val localEnvProps = Properties().apply {
  val envFile = rootProject.file(".env")
  if (envFile.exists()) {
    envFile.inputStream().use { load(it) }
  }
}
val resolvedGeminiKey: String =
  (localEnvProps.getProperty("GEMINI_API_KEY") ?: System.getenv("GEMINI_API_KEY") ?: "")
    .trim()
    .removeSurrounding("\"")
    .removeSurrounding("'")
    .takeIf { it != "MY_GEMINI_API_KEY" }
    .orEmpty()
val escapedGeminiKey = resolvedGeminiKey.replace("\\", "\\\\").replace("\"", "\\\"")

val ciVersionName = System.getenv("APP_VERSION_NAME")
  ?.trim()
  ?.removePrefix("v")
  ?.removePrefix("V")
  ?.takeIf { it.isNotBlank() }
val ciVersionCode = System.getenv("APP_VERSION_CODE")?.trim()?.toIntOrNull()

android {
  namespace = "com.carhub.app"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.carhub.app"
    minSdk = 26
    targetSdk = 36
    versionCode = ciVersionCode ?: 10300
    versionName = ciVersionName ?: "1.3.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "GEMINI_API_KEY", "\"$escapedGeminiKey\"")
  }

  signingConfigs {
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
    create("release") {
      val envKeystorePath = System.getenv("KEYSTORE_PATH")
      val envStorePassword = System.getenv("STORE_PASSWORD")
      val envKeyPassword = System.getenv("KEY_PASSWORD")
      val uploadKeystore = envKeystorePath?.let { file(it) } ?: file("${rootDir}/my-upload-key.jks")
      if (uploadKeystore.exists() && !envStorePassword.isNullOrBlank() && !envKeyPassword.isNullOrBlank()) {
        storeFile = uploadKeystore
        storePassword = envStorePassword
        keyAlias = System.getenv("KEY_ALIAS") ?: "upload"
        keyPassword = envKeyPassword
      } else {
        // Fallback to debug.keystore so assembleRelease never fails when signing env vars are absent
        storeFile = file("${rootDir}/debug.keystore")
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
      }
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debugConfig")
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

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
    }
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.car.app)
  implementation(libs.androidx.car.app.projected)
  implementation(libs.play.services.auth)
  implementation(libs.play.services.location)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.okhttp)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.robolectric)

  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)

  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)

  "ksp"(libs.androidx.room.compiler)
}
