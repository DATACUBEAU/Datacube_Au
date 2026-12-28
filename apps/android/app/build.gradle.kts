import java.util.Properties
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.UnresolvedDependencyResult

plugins {
 alias(libs.plugins.android.application)
 alias(libs.plugins.kotlin.android)
 alias(libs.plugins.kotlin.compose)
 alias(libs.plugins.ksp)
 alias(libs.plugins.kotlin.serialization)
}

// Gradle does not automatically expose arbitrary local.properties entries as
// project properties. Read Android local.properties and ignored dotenv files
// explicitly so the APK never silently ships with blank Supabase credentials.
val androidBuildProperties = Properties()
listOf(
    rootProject.file("../../.env"),
    rootProject.file("../../.env.local"),
    rootProject.file("../../.env.development.local"),
    rootProject.file("local.properties")
).filter { it.isFile }.forEach { file ->
    file.inputStream().use { androidBuildProperties.load(it) }
}

fun configuredValue(vararg names: String): String? {
    for (name in names) {
        val value = providers.gradleProperty(name).orNull
            ?: androidBuildProperties.getProperty(name)
            ?: System.getenv(name)
        if (!value.isNullOrBlank()) {
            return value.trim().removeSurrounding("\"").removeSurrounding("'")
        }
    }
    return null
}

fun buildConfigLiteral(value: String): String = groovy.json.JsonOutput.toJson(value)

val supabaseUrl = configuredValue("SUPABASE_URL", "NEXT_PUBLIC_SUPABASE_URL") ?: ""
val supabaseAnonKey = configuredValue("SUPABASE_ANON_KEY", "NEXT_PUBLIC_SUPABASE_ANON_KEY") ?: ""
val authWebsiteUrl = configuredValue("AUTH_WEBSITE_URL") ?: "https://datacube.fabianodev.xyz"
// Select at build time, never infer the ad provider from installer metadata.
// Registered identifiers are public. CI may override them per channel.
val distributionChannel = providers.gradleProperty("datacubeDistribution").orNull ?: "development"
val providerContractTests = providers.gradleProperty("datacubeProviderContracts").orNull == "true"
val unsignedWebsiteReview = providers.gradleProperty("datacubeUnsignedWebsiteReview").orNull == "true"
val unsignedOppoReview = providers.gradleProperty("datacubeUnsignedOppoReview").orNull == "true"
if (unsignedOppoReview) {
    require(distributionChannel == "oppo") { "Unsigned OPPO review requires the OPPO channel." }
}
val unsignedDistributionReview = unsignedWebsiteReview || unsignedOppoReview
// Provider identifiers are public APK configuration, never API secrets.
val adCompileCheck = providers.gradleProperty("nativeAdCompileCheck").orNull == "true"
require(!adCompileCheck || unsignedDistributionReview)
val adAppId = when (distributionChannel) {
    "website" -> configuredValue("STARTIO_APP_ID") ?: "211445413"
    "oppo" -> configuredValue("ADMOB_APP_ID") ?: "ca-app-pub-7327532205557721~8270420292"
    else -> null
}.orEmpty()
val nativeUnit = if (distributionChannel == "oppo") (configuredValue("ADMOB_NATIVE_AD_UNIT_ID") ?: "ca-app-pub-7327532205557721/1256263264") else ""
// A native unit cannot serve a full-screen interstitial.
val welcomeAdUnit = if (distributionChannel == "oppo")
    (configuredValue("ADMOB_INTERSTITIAL_AD_UNIT_ID") ?: "ca-app-pub-7327532205557721/6261457178") else ""
if (welcomeAdUnit.isNotEmpty()) {
    require(welcomeAdUnit.matches(Regex("ca-app-pub-[0-9]{16}/[0-9]{10}")) &&
        welcomeAdUnit != nativeUnit && welcomeAdUnit.substringBefore('/') == adAppId.substringBefore('~')) {
        "Provide a distinct interstitial unit for this publisher"
    }
}
// Only use a dedicated rewarded placement after the verification backend is ready.
val rewardedUnit = if (distributionChannel == "oppo") configuredValue("ADMOB_REWARDED_AD_UNIT_ID").orEmpty() else ""
if (rewardedUnit.isNotBlank()) {
    require(rewardedUnit.matches(Regex("ca-app-pub-[0-9]{16}/[0-9]{10}")) &&
        rewardedUnit !in setOf(nativeUnit, welcomeAdUnit) &&
        rewardedUnit.substringBefore('/') == adAppId.substringBefore('~'))
}
val withNativeSdk = adCompileCheck || (!unsignedDistributionReview && (adAppId.isNotEmpty() || nativeUnit.isNotEmpty()))
if (withNativeSdk) {
    if (distributionChannel == "website") require(adAppId.matches(Regex("[0-9]{6,16}"))) { "Invalid STARTIO_APP_ID" }
    else require(adAppId.matches(Regex("ca-app-pub-[0-9]{16}~[0-9]{10}")) &&
        nativeUnit.matches(Regex("ca-app-pub-[0-9]{16}/[0-9]{10}")) &&
        adAppId.substringBefore('~') == nativeUnit.substringBefore('/') &&
        !adAppId.startsWith("ca-app-pub-3940256099942544")) { "Set matching production ADMOB_APP_ID and ADMOB_NATIVE_AD_UNIT_ID" }
}
if (unsignedWebsiteReview) {
    require(distributionChannel == "website") { "Unsigned website review requires the website channel." }
    require(providers.environmentVariable("ANDROID_PERSONAL_DEBUG_KEYSTORE_PATH").orNull.isNullOrBlank()) {
        "Unsigned review must run without the registered signing key."
    }
}
val releaseKeystorePath = providers.environmentVariable("ANDROID_RELEASE_KEYSTORE_PATH").orNull
val releaseKeyAlias = providers.environmentVariable("ANDROID_RELEASE_KEY_ALIAS").orNull
val releaseStorePassword = providers.environmentVariable("ANDROID_RELEASE_STORE_PASSWORD").orNull
val releaseKeyPassword = providers.environmentVariable("ANDROID_RELEASE_KEY_PASSWORD").orNull
if (distributionChannel in setOf("website", "oppo") && !unsignedDistributionReview) {
    require(!releaseKeystorePath.isNullOrBlank()) { "Distribution APK requires ANDROID_RELEASE_KEYSTORE_PATH." }
    require(!releaseKeyAlias.isNullOrBlank()) { "Distribution APK requires ANDROID_RELEASE_KEY_ALIAS." }
    require(!releaseStorePassword.isNullOrBlank()) { "Distribution APK requires ANDROID_RELEASE_STORE_PASSWORD." }
    require(!releaseKeyPassword.isNullOrBlank()) { "Distribution APK requires ANDROID_RELEASE_KEY_PASSWORD." }
}
require(distributionChannel in setOf("development", "website", "oppo")) {
    "Unsupported DataCube AU distribution channel."
}
if (supabaseUrl.isNullOrBlank() || !supabaseUrl.startsWith("https://") || supabaseAnonKey.isNullOrBlank()) {
    throw GradleException(
        "DataCube AU Android build is missing Supabase configuration. Add SUPABASE_URL and " +
            "SUPABASE_ANON_KEY to apps/android/local.properties, or set NEXT_PUBLIC_SUPABASE_URL " +
            "and NEXT_PUBLIC_SUPABASE_ANON_KEY in the repository-root .env.local. Do not use a service-role key."
    )
}

android {
 namespace = "au.datacube.app"
 compileSdk = 35
 defaultConfig {
     applicationId = "au.datacube.app"
     minSdk = 26
     targetSdk = 35
     // Every published APK is assigned a stable increasing versionCode from
     // the full main-branch Git history. Local builds keep a safe default.
     versionCode = providers.gradleProperty("datacubeVersionCode").orNull
         ?.toIntOrNull()?.takeIf { it >= 4 } ?: 4
     versionName = providers.gradleProperty("datacubeVersionName").orNull
         ?.takeIf { it.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")) }
         ?: "1.0.3"
     testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
     // Direct-download test build: ship only ARM64 native libraries instead of
     // bundling ARM32/x86/x64 runtimes into one universal APK. Does not affect
     // ordinary CI/emulator builds or the Play Store App Bundle.
     if (providers.gradleProperty("datacubeArm64Only").orNull == "true") {
         ndk { abiFilters += "arm64-v8a" }
     }
     buildConfigField("String", "SUPABASE_URL", buildConfigLiteral(supabaseUrl))
     buildConfigField("String", "SUPABASE_ANON_KEY", buildConfigLiteral(supabaseAnonKey))
     buildConfigField("String", "AUTH_WEBSITE_URL", buildConfigLiteral(authWebsiteUrl))
     buildConfigField("String", "NATIVE_APP_ID", buildConfigLiteral(if (withNativeSdk) adAppId else ""))
     buildConfigField("String", "REWARDED_UNIT", buildConfigLiteral(if (withNativeSdk) rewardedUnit else ""))
     buildConfigField("String", "WELCOME_AD_UNIT", buildConfigLiteral(if (withNativeSdk) welcomeAdUnit else ""))
     buildConfigField("String", "NATIVE_UNIT", buildConfigLiteral(if (withNativeSdk) nativeUnit else ""))
     manifestPlaceholders["nativeAdMobAppId"] = adAppId
     buildConfigField("String", "DISTRIBUTION_CHANNEL", buildConfigLiteral(distributionChannel))
 }
 providers.environmentVariable("ANDROID_PERSONAL_DEBUG_KEYSTORE_PATH").orNull?.let { keystorePath ->
     signingConfigs.named("debug") {
         storeFile = rootProject.file(keystorePath)
     }
 }
 if (distributionChannel in setOf("website", "oppo") && !unsignedDistributionReview) {
     signingConfigs.create("distributionRelease") {
         storeFile = rootProject.file(requireNotNull(releaseKeystorePath))
         keyAlias = requireNotNull(releaseKeyAlias)
         storePassword = requireNotNull(releaseStorePassword)
         keyPassword = requireNotNull(releaseKeyPassword)
         storeType = "JKS"
     }
     buildTypes.getByName("release").signingConfig = signingConfigs.getByName("distributionRelease")
 }
 // Only the website build includes the direct APK installer permission/provider.
 if (distributionChannel == "website") {
     sourceSets.getByName("debug").manifest.srcFile("src/website/AndroidManifest.xml")
     sourceSets.getByName("release").manifest.srcFile("src/website/AndroidManifest.xml")
 }
 sourceSets.getByName("debug").java.srcDir("src/noAds/java")
 sourceSets.getByName("release").apply {
     if (withNativeSdk) {
         java.srcDir("src/nativeCommon/java")
         java.srcDir("src/${distributionChannel}Ads/java")
         manifest.srcFile("src/${distributionChannel}Ads/AndroidManifest.xml")
     } else java.srcDir("src/noAds/java")
 }
 if (providerContractTests) {
     sourceSets.getByName("test").java.srcDir("src/providerContractTest/java")
 }
 buildFeatures {
     compose = true
     buildConfig = true
 }
 compileOptions {
     sourceCompatibility = JavaVersion.VERSION_17
     targetCompatibility = JavaVersion.VERSION_17
 }

}

 // Review the exact website release inputs without creating an installable debug variant.
androidComponents {
    if (unsignedWebsiteReview) {
        beforeVariants { variant ->
            variant.enable = variant.buildType == "release"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
 constraints {
     implementation("com.google.guava:guava:33.7.2-android") {
         because("MediaPipe requests the older Guava Android release affected by GHSA-xxph-c9ww-hj94")
     }
     implementation("com.google.protobuf:protobuf-javalite:4.27.5") {
         because("MediaPipe tasks-core requests protobuf-javalite affected by GHSA-735f-pc8j-v9w8")
     }
 }
 implementation(platform(libs.compose.bom))
 implementation(libs.activity.compose)
 implementation(libs.compose.ui)
 implementation(libs.compose.animation)
 implementation(libs.compose.preview)
 implementation(libs.compose.material3)
 implementation(libs.compose.icons)
 implementation(libs.lifecycle.runtime)
 implementation(libs.lifecycle.viewmodel)
 implementation(libs.lifecycle.viewmodel.compose)
 implementation(libs.lifecycle.runtime.compose)
 implementation(libs.navigation.compose)
 implementation(libs.room.runtime)
 implementation(libs.room.ktx)
 implementation(libs.work.runtime)
 implementation(libs.datastore.preferences)
 implementation(libs.supabase.auth)
 implementation(libs.supabase.postgrest)
 implementation(libs.supabase.compose.auth)
 implementation(libs.ktor.client.android)
 implementation(libs.coil.compose)
 implementation(libs.splashscreen)
 implementation(libs.pdfium.android)
 implementation(libs.mediapipe.retrieval)
 implementation(libs.mediapipe.audio)
 implementation(libs.litert.lm)
 ksp(libs.room.compiler)
 testImplementation(libs.junit)
 if (withNativeSdk && distributionChannel == "website") releaseImplementation("com.startapp:inapp-sdk:5.3.1")
 if (withNativeSdk && distributionChannel == "oppo") {
     releaseImplementation("com.google.android.gms:play-services-ads:25.5.0")
     releaseImplementation("com.google.android.ump:user-messaging-platform:3.2.0")
 }
 // Only opt-in compatibility jobs resolve external SDKs; ordinary CI stays independent.
 if (providerContractTests) {
     testImplementation("com.google.android.gms:play-services-ads:25.5.0")
     testImplementation("com.startapp:inapp-sdk:5.3.1")
 }
 androidTestImplementation(libs.androidx.test.core)
 androidTestImplementation(libs.androidx.test.runner)
 androidTestImplementation(libs.androidx.test.ext.junit)
 androidTestImplementation(platform(libs.compose.bom))
 androidTestImplementation(libs.compose.ui.test)
 androidTestImplementation(libs.ktor.client.mock)
 androidTestImplementation(libs.junit)
 androidTestImplementation(libs.pdfbox.android)
 debugImplementation(libs.compose.tooling)
 debugImplementation(libs.compose.ui.test.manifest)
}

// Kotlin 2.4 requires the compilerOptions DSL.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}


// Record selected release dependency versions for the published build evidence.
tasks.register("writeReleaseRuntimeInventory") {
    doLast {
        require(distributionChannel in setOf("oppo", "website"))
        val graph = configurations.getByName("releaseRuntimeClasspath").incoming.resolutionResult
        check(graph.allDependencies.none { it is UnresolvedDependencyResult }) {
            "Cannot audit an incomplete release dependency graph"
        }
        val modules = graph.allComponents.mapNotNull { it.id as? ModuleComponentIdentifier }
            .map { "${it.group}:${it.module}:${it.version}" }.distinct().sorted()
        check(modules.isNotEmpty())
        val inventory = layout.buildDirectory.file("$distributionChannel-review/runtime-modules.txt").get().asFile
        inventory.parentFile.mkdirs()
        inventory.writeText(modules.joinToString("\n", postfix = "\n"))
        // Capture only the effective public placement fields. No signing or session data.
        val fields = mapOf(
            "DISTRIBUTION_CHANNEL" to distributionChannel,
            "NATIVE_APP_ID" to adAppId,
            "NATIVE_UNIT" to nativeUnit,
            "WELCOME_AD_UNIT" to welcomeAdUnit,
            "REWARDED_UNIT" to rewardedUnit
        )
        inventory.resolveSibling("ad-config.json").writeText(groovy.json.JsonOutput.toJson(fields))
    }
}
