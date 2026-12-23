import java.util.Properties

plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.plugin.compose")
  id("org.jetbrains.kotlin.plugin.serialization")
}

val keyFile = rootProject.file("keys/signing.properties")
val signing = Properties().apply { if (keyFile.exists()) keyFile.inputStream().use(::load) }

android {
  namespace = "org.foxgirls.tenko"
  compileSdk { version = release(37) }
  buildToolsVersion = "36.0.0"

  defaultConfig {
    applicationId = "org.foxgirls.tenko"
    minSdk = 26
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    targetSdk = 36
    versionCode = 1
    versionName = "1.0.0"
    // -Pabi=x86_64 for the emulator
    ndk { abiFilters += (findProperty("abi") as String? ?: "arm64-v8a").split(",") }
  }
  signingConfigs {
    if (keyFile.exists()) create("release") {
      storeFile = rootProject.file("keys/${signing["storeFile"]}")
      storePassword = signing["password"] as String
      keyAlias = signing["alias"] as String
      keyPassword = signing["password"] as String
    }
  }
  buildTypes {
    release {
      isMinifyEnabled = !project.hasProperty("quick")
      isShrinkResources = !project.hasProperty("quick")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    }
  }
  testBuildType = if (project.hasProperty("quick")) "release" else "debug"
  buildFeatures { compose = true; buildConfig = true }
  packaging { jniLibs.useLegacyPackaging = true }
  testOptions { unitTests.isReturnDefaultValues = true }
  lint { checkReleaseBuilds = false }
}

dependencies {
  val media3 = "1.11.2"
  implementation("androidx.media3:media3-exoplayer:$media3")
  implementation("androidx.media3:media3-session:$media3")
  implementation("androidx.media3:media3-datasource:$media3")
  implementation("androidx.media3:media3-database:$media3")
  implementation("androidx.media3:media3-cast:$media3")
  implementation("androidx.mediarouter:mediarouter:1.9.1")
  implementation("androidx.appcompat:appcompat:1.7.1")
  implementation("androidx.palette:palette-ktx:1.0.0")

  implementation(platform("androidx.compose:compose-bom:2026.09.00"))
  implementation("androidx.compose.foundation:foundation")
  implementation("androidx.compose.animation:animation")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.navigation:navigation-compose:2.10.2")
  implementation("androidx.activity:activity-compose:1.13.1")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
  implementation("androidx.core:core-ktx:1.20.0")
  implementation("androidx.core:core-splashscreen:1.2.0")
  implementation("androidx.sqlite:sqlite-bundled:2.7.1")
  implementation("io.coil-kt.coil3:coil-compose:3.6.3")
  implementation("com.composables:icons-lucide-android:2.2.1")
  implementation("sh.calvin.reorderable:reorderable:3.1.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

  testImplementation("junit:junit:4.13.2")
  testImplementation("androidx.sqlite:sqlite-bundled-jvm:2.7.1")
  androidTestImplementation("androidx.test:runner:1.7.0")
  androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
