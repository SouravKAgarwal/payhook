import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.services)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val releaseStorePath = System.getenv("PAYHOOK_KEYSTORE_PATH")
    ?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
val releaseStorePassword = System.getenv("PAYHOOK_KEYSTORE_PASSWORD")
    ?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
val releaseKeyAlias = System.getenv("PAYHOOK_KEY_ALIAS")
    ?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
val releaseKeyPassword = System.getenv("PAYHOOK_KEY_PASSWORD")
    ?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = (releaseStorePath != null) &&
    (releaseStorePassword != null) &&
    (releaseKeyAlias != null) &&
    (releaseKeyPassword != null)

val ciVersionCode = System.getenv("PAYHOOK_VERSION_CODE")?.toIntOrNull()
val ciVersionName = System.getenv("PAYHOOK_VERSION_NAME")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.codily.payhook"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.codily.payhook"
        minSdk = 26
        targetSdk = 37
        versionCode = ciVersionCode ?: 100
        versionName = ciVersionName ?: "2.2.757-dev"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = true
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "src/main/keepRules/rules.keep",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    packaging {
        jniLibs {
            keepDebugSymbols += "**/libdatastore_shared_counter.so"
            keepDebugSymbols += "**/libandroidx.graphics.path.so"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                if (Runtime.version().feature() >= 24) {
                    it.jvmArgs(
                        "--enable-native-access=ALL-UNNAMED",
                        "--sun-misc-unsafe-memory-access=allow",
                    )
                }
            }
        }
    }
}

/**
 * Single-pass unit-test manifest merger used in place of AGP's two-pass ProcessTestManifest so
 * `tools:node="remove"` rules (such as disabling WorkManagerInitializer) resolve against AAR
 * manifests in one pass without spurious Pass-1 warnings.
 */
abstract class MergeUnitTestManifestTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifestOverlaysAndMain: ListProperty<RegularFile>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val libraryManifests: ConfigurableFileCollection

    @get:Input
    abstract val applicationId: Property<String>

    @get:Input
    abstract val namespace: Property<String>

    @get:Input
    abstract val minSdkVersion: Property<String>

    @get:Input
    @get:Optional
    abstract val targetSdkVersion: Property<String>

    @get:Input
    abstract val debuggable: Property<Boolean>

    @get:Input
    abstract val manifestPlaceholders: MapProperty<String, String>

    @get:OutputFile
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun merge() {
        val sources = manifestOverlaysAndMain.get().asSequence().map { it.asFile }.filter { it.isFile }.toList()
        val mainManifest = sources.lastOrNull()
            ?: throw GradleException("No main AndroidManifest.xml found for unit test manifest merge.")
        val overlays = sources.dropLast(1)
        val gradleLogger = logger
        val iLogger = object : com.android.utils.ILogger {
            override fun error(t: Throwable?, msgFormat: String?, vararg args: Any?) {
                val msg = formatMessage(msgFormat, args)
                if (t != null) gradleLogger.error(msg, t) else gradleLogger.error(msg)
            }

            override fun warning(msgFormat: String, vararg args: Any?) {
                gradleLogger.warn(formatMessage(msgFormat, args))
            }

            override fun info(msgFormat: String, vararg args: Any?) {
                gradleLogger.info(formatMessage(msgFormat, args))
            }

            override fun verbose(msgFormat: String, vararg args: Any?) {
                gradleLogger.debug(formatMessage(msgFormat, args))
            }

            private fun formatMessage(msgFormat: String?, args: Array<out Any?>): String =
                if (msgFormat == null) "" else if (args.isEmpty()) msgFormat else String.format(msgFormat, *args)
        }

        val invoker = com.android.manifmerger.ManifestMerger2.newMerger(
            mainManifest,
            iLogger,
            com.android.manifmerger.ManifestMerger2.MergeType.APPLICATION,
        )
            .addFlavorAndBuildTypeManifests(*overlays.toTypedArray())
            .setPlaceHolderValues(
                manifestPlaceholders.get().filterKeys { key -> (key != "applicationId") && (key != "packageName") },
            )
            .setNamespace(namespace.get())
            .setOverride(com.android.manifmerger.ManifestSystemProperty.Document.PACKAGE, applicationId.get())
            .setOverride(com.android.manifmerger.ManifestSystemProperty.UsesSdk.MIN_SDK_VERSION, minSdkVersion.get())
            .withFeatures(
                com.android.manifmerger.ManifestMerger2.Invoker.Feature.DISABLE_MINSDKLIBRARY_CHECK,
                com.android.manifmerger.ManifestMerger2.Invoker.Feature.REMOVE_TOOLS_DECLARATIONS,
                com.android.manifmerger.ManifestMerger2.Invoker.Feature.CHECK_IF_PACKAGE_IN_MAIN_MANIFEST,
            )

        libraryManifests.files.forEachIndexed { index, file ->
            invoker.addLibraryManifest("${index}_${file.parentFile?.name ?: file.name}", file)
        }
        targetSdkVersion.orNull?.let { target ->
            invoker.setOverride(com.android.manifmerger.ManifestSystemProperty.UsesSdk.TARGET_SDK_VERSION, target)
        }
        if (debuggable.get()) {
            invoker.withFeatures(com.android.manifmerger.ManifestMerger2.Invoker.Feature.DEBUGGABLE)
        }

        val report = invoker.merge()
        when (report.result) {
            com.android.manifmerger.MergingReport.Result.ERROR -> {
                report.log(iLogger)
                throw GradleException(report.reportString)
            }
            com.android.manifmerger.MergingReport.Result.WARNING -> report.log(iLogger)
            else -> Unit
        }
        val mergedXml = report.getMergedDocument(
            com.android.manifmerger.MergingReport.MergedManifestKind.MERGED,
        ) ?: throw GradleException("Manifest merger returned no merged document.")
        val outFile = mergedManifest.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.writeText(mergedXml, Charsets.UTF_8)
    }
}

androidComponents {
    onVariants { variant ->
        val unitTest = variant.hostTests["UnitTest"] ?: return@onVariants
        val variantLabel = variant.name.replaceFirstChar { it.uppercaseChar() }
        val unitTestManifestView = unitTest.runtimeConfiguration.incoming.artifactView {
            attributes {
                attribute(
                    Attribute.of("artifactType", String::class.java),
                    "android-manifest",
                )
            }
        }
        val mergeUnitTestManifestTask = tasks.register<MergeUnitTestManifestTask>(
            "merge${variantLabel}SinglePassUnitTestManifest",
        ) {
            group = "build"
            description = "Merges the $variantLabel unit test manifest with AAR manifests in a single pass."
            manifestOverlaysAndMain.set(
                unitTest.sources.manifests.all.zip(variant.sources.manifests.all) { testManifests, appManifests ->
                    testManifests + appManifests
                },
            )
            libraryManifests.from(unitTestManifestView.files)
            applicationId.set(variant.applicationId)
            namespace.set(variant.namespace)
            minSdkVersion.set(variant.minSdk.codename ?: variant.minSdk.apiLevel.toString())
            targetSdkVersion.set(variant.targetSdk.codename ?: variant.targetSdk.apiLevel.toString())
            debuggable.set(variant.debuggable)
            manifestPlaceholders.set(variant.manifestPlaceholders)
        }
        unitTest.artifacts
            .use(mergeUnitTestManifestTask)
            .wiredWith(MergeUnitTestManifestTask::mergedManifest)
            .toCreate(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    }
}

kotlin {
    compilerOptions {
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_4)
    }
}

abstract class VerifyReleaseSigningTask : DefaultTask() {
    @get:Input
    abstract val signingConfigured: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val storeFilePath: Property<String>

    @TaskAction
    fun verify() {
        val path = storeFilePath.orNull
        if (!signingConfigured.get() || path.isNullOrBlank()) {
            throw GradleException(
                "Release signing credentials are missing. Configure PAYHOOK_KEYSTORE_PATH/PASSWORD/ALIAS/KEY_PASSWORD " +
                    "or keystore.properties. Debug signing fallback is disabled.",
            )
        }
        val storeFile = File(path)
        if (!storeFile.exists()) {
            throw GradleException("Release keystore file not found at ${storeFile.absolutePath}")
        }
    }
}

val signingConfiguredFlag = hasReleaseSigning
val resolvedStoreFilePath = releaseStorePath?.let { rootProject.file(it).absolutePath }

val verifyReleaseSigning = tasks.register<VerifyReleaseSigningTask>("verifyReleaseSigning") {
    group = "verification"
    description = "Verifies release signing credentials before release packaging."
    signingConfigured.set(signingConfiguredFlag)
    storeFilePath.set(resolvedStoreFilePath)
}

tasks.matching {
    it.name.contains("Release") &&
        (it.name.startsWith("assemble") || it.name.startsWith("bundle") || it.name.startsWith("package"))
}.configureEach {
    dependsOn(verifyReleaseSigning)
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.play.services.code.scanner)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)
    implementation(libs.zxing.core)
    implementation(libs.hilt.android)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.hilt.navigation.compose)
    ksp(libs.hilt.compiler)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core.ktx)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
