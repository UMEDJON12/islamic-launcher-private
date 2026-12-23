plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
}
android {
    namespace = "com.muslimtj.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "com.muslimtj.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        resourceConfigurations.addAll(listOf("en", "ru", "tg"))
    }
    val keyFile = providers.environmentVariable("MUSLIM_TJ_KEYSTORE")
    if (keyFile.isPresent) {
        signingConfigs.create("production") {
            storeFile = file(keyFile.get())
            storePassword = providers.environmentVariable("MUSLIM_TJ_PASSWORD").get()
            keyAlias = "muslim-tj"
            keyPassword = providers.environmentVariable("MUSLIM_TJ_PASSWORD").get()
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
    implementation("androidx.fragment:fragment-ktx:1.6.2")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
kapt { arguments { arg("room.schemaLocation", file("schemas").path) } }
