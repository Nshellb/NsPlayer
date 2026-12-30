import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun prop(name: String): String? =
    (project.findProperty(name) as String?) ?: localProps.getProperty(name)

fun signingProp(name: String): String? =
    (project.findProperty(name) as String?) ?:
        keystoreProps.getProperty(name) ?:
        localProps.getProperty(name)

fun escapeBuildConfig(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

val notionToken = prop("NOTION_TOKEN") ?: ""
val notionVersion = prop("NOTION_VERSION") ?: ""
val notionDataSourceId = prop("NOTION_DATA_SOURCE_ID") ?: ""
val releaseStoreFile = signingProp("storeFile")?.takeIf { it.isNotBlank() }
val releaseStorePassword = signingProp("storePassword")?.takeIf { it.isNotBlank() }
val releaseKeyAlias = signingProp("keyAlias")?.takeIf { it.isNotBlank() }
val releaseKeyPassword = signingProp("keyPassword")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "com.nshell.nsplayer"
    compileSdk {
        version = release(36)
    }
    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.nshell.nsplayer"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(requireNotNull(releaseStoreFile))
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }

    flavorDimensions += "monetization"
    productFlavors {
        create("noAds") {
            dimension = "monetization"
        }
        create("ads") {
            dimension = "monetization"
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "NOTION_TOKEN", "\"${escapeBuildConfig(notionToken)}\"")
            buildConfigField("String", "NOTION_VERSION", "\"${escapeBuildConfig(notionVersion)}\"")
            buildConfigField(
                "String",
                "NOTION_DATA_SOURCE_ID",
                "\"${escapeBuildConfig(notionDataSourceId)}\""
            )
        }
        release {
            buildConfigField("String", "NOTION_TOKEN", "\"\"")
            buildConfigField("String", "NOTION_VERSION", "\"${escapeBuildConfig(notionVersion)}\"")
            buildConfigField(
                "String",
                "NOTION_DATA_SOURCE_ID",
                "\"${escapeBuildConfig(notionDataSourceId)}\""
            )
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.livedata)
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation(libs.glide)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    "adsImplementation"(libs.play.services.ads)
    "adsImplementation"(libs.google.ump)
    testImplementation(libs.junit)
    testImplementation("androidx.arch.core:core-testing:2.2.0")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
