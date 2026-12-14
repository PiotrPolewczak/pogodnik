import java.util.zip.ZipFile
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

// Klucz OpenRouteService dewelopera (plik spoza gita) — tylko do buildów debug; wydania nigdy go nie zawierają.
// Publiczne repozytorium (kod Apache-2.0, polityka prywatności, wydania GitHub Releases dla wariantu `direct`).
val repoUrl = "https://github.com/PiotrPolewczak/pogodnik"
val appVersionName = "0.1.0"

val devOrsApiKey: String = rootProject.file(".ors_api_key").takeIf { it.isFile }?.readText()?.trim().orEmpty()

/** Literał Javy dla `buildConfigField` — ucieka `\`, `"` i znaki sterujące. */
fun String.asJavaStringLiteral(): String = buildString {
    append('"')
    for (c in this@asJavaStringLiteral) when {
        c == '\\' || c == '"' -> append('\\').append(c)
        c < ' ' || c.code == 0x7f -> append("\\u%04x".format(c.code))
        else -> append(c)
    }
    append('"')
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.readText(Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .reader()
            .use { load(it) }
    }
}

android {
    namespace = "pl.pogodnik"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "pl.pogodnik"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Manifest OTA z najnowszego wydania na GitHubie (używa go tylko wariant `direct`).
        buildConfigField("String", "OTA_MANIFEST_URL", "\"$repoUrl/releases/latest/download/update.json\"")
        // Identyfikacja wymagana przez MET Norway i Nominatim — adres projektu zamiast prywatnego e-maila.
        buildConfigField("String", "HTTP_USER_AGENT", "\"Pogodnik/$appVersionName (+$repoUrl)\"")
        buildConfigField("String", "REPO_URL", "\"$repoUrl\"")
        buildConfigField("String", "PRIVACY_URL", "\"$repoUrl/blob/main/PRIVACY.md\"")
        buildConfigField("String", "DEV_ORS_API_KEY", "\"\"")
        buildConfigField(
            "String",
            "BUILD_DATE",
            "\"${LocalDate.now(ZoneOffset.UTC)}\"",
        )
    }

    flavorDimensions += "distribution"
    productFlavors {
        // Google Play: bez samoaktualizacji APK (REQUEST_INSTALL_PACKAGES) i bez SCHEDULE_EXACT_ALARM.
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "EXACT_ALARMS_SUPPORTED", "false")
            // Regulamin api.met.no (rew. 2026-11-05): aplikacje mobilne nie łączą się bezpośrednio — tylko przez proxy,
            // którego publiczna wersja nie ma. MET Norway zostaje wyłącznie w wariancie `direct`.
            buildConfigField("boolean", "MET_NORWAY_ENABLED", "false")
        }
        // GitHub Releases / sideload: aktualizacje OTA i opcjonalna dokładna godzina porannego skrótu.
        create("direct") {
            dimension = "distribution"
            buildConfigField("boolean", "EXACT_ALARMS_SUPPORTED", "true")
            buildConfigField("boolean", "MET_NORWAY_ENABLED", "true")
        }
    }

    signingConfigs {
        val storeFilePath = keystoreProperties.getProperty("storeFile")?.trim().orEmpty()
        if (storeFilePath.isNotEmpty()) {
            create("release") {
                storeFile = file(storeFilePath)
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Wygoda dewelopera: klucz z lokalnego `.ors_api_key`, gdy w aplikacji nie zapisano własnego.
            buildConfigField("String", "DEV_ORS_API_KEY", devOrsApiKey.asJavaStringLiteral())
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfigs.findByName("release")?.let {
                signingConfig = it
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.window)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
}

// Kontrola wydania Google Play: scalony manifest `playRelease` nie może deklarować uprawnień
// samoaktualizacji ani dokładnych alarmów (także dodanych przez biblioteki).
val forbiddenPlayPermissions = listOf(
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.SCHEDULE_EXACT_ALARM",
    "android.permission.USE_EXACT_ALARM",
)
androidComponents {
    onVariants(selector().withFlavor("distribution" to "play")) { variant ->
        val manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        val check = tasks.register("verify${variant.name.replaceFirstChar { it.uppercase() }}Permissions") {
            group = "verification"
            description = "Sprawdza, że scalony manifest ${variant.name} nie zawiera zakazanych uprawnień."
            inputs.file(manifest)
            doLast {
                val text = manifest.get().asFile.readText()
                val found = forbiddenPlayPermissions.filter { "\"$it\"" in text }
                check(found.isEmpty()) { "Wariant ${variant.name} deklaruje zakazane uprawnienia: $found" }
            }
        }
        if (variant.buildType == "release") {
            val cap = variant.name.replaceFirstChar { c -> c.uppercase() }
            tasks.matching { it.name == "assemble$cap" || it.name == "bundle$cap" }
                .configureEach { finalizedBy(check) }
        }
    }
}

// Kontrola wydań: żaden APK ani AAB release (play i direct) nie może zawierać lokalnego klucza OpenRouteService.
/** Liczba WebP w APK/AAB ≥ liczba teł bg_*.webp (ścieżki zasobów w wydaniu są skracane, więc liczymy pliki). */
fun File.assertBackgrounds(expected: Int) {
    check(expected > 0) { "Brak teł bg_*.webp w src/main/res/drawable-nodpi" }
    val webp = ZipFile(this).use { zip -> zip.entries().asSequence().count { it.name.endsWith(".webp") } }
    check(webp >= expected) { "$name: $webp plików WebP, oczekiwano co najmniej $expected teł" }
}

fun ZipFile.assertNoBytes(needle: ByteArray, label: String) {
    entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
        val bytes = getInputStream(entry).readBytes()
        val found = bytes.size >= needle.size && (0..bytes.size - needle.size).any { i ->
            bytes[i] == needle[0] && needle.indices.all { j -> bytes[i + j] == needle[j] }
        }
        check(!found) { "$label: ${entry.name} zawiera klucz deweloperski OpenRouteService" }
    }
}
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val apkDir = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.APK)
        val bundle = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.BUNDLE)
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val apkCheck = tasks.register("verify${name}HasNoDevKeys") {
            group = "verification"
            description = "Sprawdza, że APK ${variant.name} nie zawiera klucza z .ors_api_key."
            inputs.dir(apkDir)
            doLast {
                if (devOrsApiKey.isEmpty()) return@doLast
                val needle = devOrsApiKey.toByteArray(Charsets.UTF_8)
                apkDir.get().asFile.walkTopDown().filter { it.extension == "apk" }.forEach { apk ->
                    ZipFile(apk).use { it.assertNoBytes(needle, apk.name) }
                }
            }
        }
        val bundleCheck = tasks.register("verify${name}BundleHasNoDevKeys") {
            group = "verification"
            description = "Sprawdza, że AAB ${variant.name} nie zawiera klucza z .ors_api_key."
            inputs.file(bundle)
            doLast {
                if (devOrsApiKey.isEmpty()) return@doLast
                val aab = bundle.get().asFile
                ZipFile(aab).use { it.assertNoBytes(devOrsApiKey.toByteArray(Charsets.UTF_8), aab.name) }
            }
        }
        // Tła stylów są wyszukiwane po nazwie (keep.xml) — shrinker zasobów nie może ich usunąć z wydania.
        val expectedBackgrounds = project.fileTree("src/main/res/drawable-nodpi") { include("bg_*.webp") }
        val backgroundCheck = tasks.register("verify${name}Backgrounds") {
            group = "verification"
            description = "Sprawdza, że APK ${variant.name} zawiera wszystkie wbudowane tła WebP."
            inputs.dir(apkDir)
            inputs.files(expectedBackgrounds)
            doLast {
                val expected = expectedBackgrounds.files.size
                apkDir.get().asFile.walkTopDown().filter { it.extension == "apk" }.forEach { it.assertBackgrounds(expected) }
            }
        }
        val bundleBackgroundCheck = tasks.register("verify${name}BundleBackgrounds") {
            group = "verification"
            description = "Sprawdza, że AAB ${variant.name} zawiera wszystkie wbudowane tła WebP."
            inputs.file(bundle)
            inputs.files(expectedBackgrounds)
            doLast { bundle.get().asFile.assertBackgrounds(expectedBackgrounds.files.size) }
        }
        tasks.matching { it.name == "assemble$name" }.configureEach { finalizedBy(apkCheck, backgroundCheck) }
        tasks.matching { it.name == "bundle$name" }.configureEach { finalizedBy(bundleCheck, bundleBackgroundCheck) }
    }
}

