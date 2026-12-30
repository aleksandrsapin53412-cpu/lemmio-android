import java.security.MessageDigest

plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
}
android {
    namespace = "dev.inkpad"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.inkpad.notes"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a","x86_64") }
    }
    flavorDimensions += "model"
    productFlavors {
        create("standard") { dimension = "model" }
        create("offline") { dimension = "model" }
    }
    buildFeatures { compose = true }
    androidResources { noCompress += "zip" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}

tasks.withType<Test>().configureEach {
    listOf("https.proxyHost", "https.proxyPort", "javax.net.ssl.trustStore").forEach { key ->
        System.getProperty(key)?.let { systemProperty(key, it) }
    }
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    maxHeapSize = "1800m"
}

val verifyOfflineModel by tasks.registering {
    val archive = layout.projectDirectory.file("src/offline/assets/ru.zip").asFile
    doLast {
        check(archive.exists()) { "Run scripts/model.sh before building Offline" }
        val digest = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use { stream ->
            val buf = ByteArray(65536)
            while (true) {
                val count = stream.read(buf)
                if (count < 0) break
                digest.update(buf, 0, count)
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } ==
            "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4")
    }
}
tasks.matching { it.name.startsWith("mergeOffline") && it.name.endsWith("Assets") }
    .configureEach { dependsOn(verifyOfflineModel) }
