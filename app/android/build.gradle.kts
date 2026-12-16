plugins {
    id("com.android.application") version "9.5.2"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("com.google.devtools.ksp") version "2.3.3"
}

android {
    namespace = "app.enduring"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.enduring"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "0.4.8"
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

abstract class PackageLicenseAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val gpl: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mitNotice: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun packageLicenses() {
        val licenses = output.get().asFile.resolve("licenses")
        gpl.get().asFile.copyTo(licenses.resolve("GPL-3.0.txt"), overwrite = true)
        mitNotice.get().asFile.copyTo(licenses.resolve("MIT.txt"), overwrite = true)
    }
}

val packageLicenseAssets = tasks.register<PackageLicenseAssets>("packageLicenseAssets") {
    gpl.set(rootProject.layout.projectDirectory.file("LICENSE"))
    mitNotice.set(rootProject.layout.projectDirectory.file("LICENSES/MIT.txt"))
    output.set(layout.buildDirectory.dir("generated/licenseAssets"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(packageLicenseAssets, PackageLicenseAssets::output)
}

dependencies {
    val roomVersion = "2.8.5"
    val pagingVersion = "3.5.3"

    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.paging:paging-compose:$pagingVersion")
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    implementation("androidx.room:room-paging:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("androidx.work:work-runtime-ktx:2.7.1")
    implementation("com.fasterxml.jackson.core:jackson-core:2.23.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.google.zxing:core:3.5.4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.paging:paging-testing:$pagingVersion")
    testImplementation("org.robolectric:robolectric:4.18.1")
}

tasks.withType<Test>().configureEach {
    inputs.file(layout.projectDirectory.file("src/main/assets/default-calendar.json"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
