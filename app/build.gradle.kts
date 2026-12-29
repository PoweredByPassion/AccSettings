import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    compileSdk = 36
    namespace = "app.owlow.accsettings"
    defaultConfig {
        applicationId = "app.owlow.accsettings"
        minSdk = 23
        targetSdk = 36
        versionCode = 202612290
        versionName = "2026.12.29"
        testInstrumentationRunner = "app.owlow.accsettings.test.AccSettingTestRunner"
        resValue("string", "version_name", versionName!!)
    }
    signingConfigs {
        create("release") {
            val localPropsFile = rootProject.file("local.properties")
            val ksFile = System.getenv("KEYSTORE_FILE")
                ?: if (localPropsFile.exists()) {
                    val props = Properties()
                    localPropsFile.inputStream().use { props.load(it) }
                    props.getProperty("KEYSTORE_FILE")
                } else null
                ?: throw GradleException("KEYSTORE_FILE not set. Add to local.properties or env.")
            val ksPass = System.getenv("KEYSTORE_PASSWORD")
                ?: if (localPropsFile.exists()) {
                    val props = Properties()
                    localPropsFile.inputStream().use { props.load(it) }
                    props.getProperty("KEYSTORE_PASSWORD")
                } else null
                ?: throw GradleException("KEYSTORE_PASSWORD not set. Add to local.properties or env.")
            val kaAlias = System.getenv("KEY_ALIAS")
                ?: if (localPropsFile.exists()) {
                    val props = Properties()
                    localPropsFile.inputStream().use { props.load(it) }
                    props.getProperty("KEY_ALIAS")
                } else null
                ?: "accsettings"
            val kaPass = System.getenv("KEY_PASSWORD")
                ?: if (localPropsFile.exists()) {
                    val props = Properties()
                    localPropsFile.inputStream().use { props.load(it) }
                    props.getProperty("KEY_PASSWORD")
                } else null
                ?: throw GradleException("KEY_PASSWORD not set. Add to local.properties or env.")
            storeFile = rootProject.file(ksFile)
            storePassword = ksPass
            keyAlias = kaAlias
            keyPassword = kaPass
        }
    }
    buildFeatures {
        compose = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-Xannotation-default-target=param-property"
        )
    }
}

dependencies {
//    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.work:work-runtime:2.9.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.navigation:navigation-compose:2.9.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("com.github.topjohnwu.libsu:core:6.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.robolectric:robolectric:4.12.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
