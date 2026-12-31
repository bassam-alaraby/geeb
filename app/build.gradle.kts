import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val releaseKeystoreProps = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.isFile) {
        propsFile.inputStream().use(::load)
    }
}

fun signingValue(envName: String, propName: String): String? =
    providers.environmentVariable(envName).orNull?.takeIf { it.isNotBlank() }
        ?: releaseKeystoreProps.getProperty(propName)?.takeIf { it.isNotBlank() }

fun resolveKeystoreFile(rawPath: String): File {
    val expanded = if (rawPath.startsWith("~/")) {
        System.getProperty("user.home") + rawPath.removePrefix("~")
    } else {
        rawPath
    }
    val candidate = File(expanded)
    return if (candidate.isAbsolute) candidate else rootProject.file(expanded)
}

val releaseStoreFileRaw = signingValue("GEEB_STORE_FILE", "storeFile")
val releaseStorePassword = signingValue("GEEB_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("GEEB_KEY_ALIAS", "keyAlias")
val releaseKeyPasswordRaw = signingValue("GEEB_KEY_PASSWORD", "keyPassword")
val releaseKeyPassword = releaseKeyPasswordRaw ?: releaseStorePassword

val hasAnyReleaseSigningInput = listOf(
    releaseStoreFileRaw,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPasswordRaw,
).any { it != null }

val releaseStoreFile = releaseStoreFileRaw?.let(::resolveKeystoreFile)
val releaseSigningError: String? = if (!hasAnyReleaseSigningInput) {
    null
} else {
    val missing = buildList {
        if (releaseStoreFile == null) add("GEEB_STORE_FILE / storeFile")
        if (releaseStorePassword == null) add("GEEB_STORE_PASSWORD / storePassword")
        if (releaseKeyAlias == null) add("GEEB_KEY_ALIAS / keyAlias")
    }
    when {
        missing.isNotEmpty() ->
            "Incomplete release signing configuration. Missing: ${missing.joinToString(", ")}."
        !releaseStoreFile!!.isFile ->
            "Configured release keystore file does not exist: ${releaseStoreFile.path}"
        else -> null
    }
}
val hasValidReleaseSigning = hasAnyReleaseSigningInput && releaseSigningError == null

if (releaseSigningError != null) {
    val errorMessage = releaseSigningError
    tasks.configureEach {
        if (name == "preReleaseBuild") {
            doFirst {
                throw GradleException(errorMessage)
            }
        }
    }
}

android {
    namespace = "dev.geeb.wallet"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "dev.geeb.wallet"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (hasValidReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasValidReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.work.runtime.ktx)

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
