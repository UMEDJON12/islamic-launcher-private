plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
}
android {
    namespace = "com.islamiclauncher.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "com.islamiclauncher.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "1.0.11"
        resourceConfigurations.addAll(listOf("en", "ru", "tg"))
    }
    val keyFile = providers.environmentVariable("ISLAMIC_LAUNCHER_KEYSTORE")
    if (keyFile.isPresent) {
        signingConfigs.create("production") {
            storeFile = file(keyFile.get())
            storePassword = providers.environmentVariable("ISLAMIC_LAUNCHER_STORE_PASSWORD").get()
            keyAlias = "islamic-launcher"
            keyPassword = providers.environmentVariable("ISLAMIC_LAUNCHER_KEY_PASSWORD").get()
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("production")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = true }
}
dependencies {
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
kapt { arguments { arg("room.schemaLocation", file("schemas").path) } }
