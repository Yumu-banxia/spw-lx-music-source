import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("java-library")
    kotlin("jvm") version "2.4.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
    id("org.jetbrains.compose") version "1.13.0"
    id("com.xuncorp.spw.workshop") version "0.1.0-dev25"
}

group = "com.lxs4spw.lx"
version = "0.6.0"

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        freeCompilerArgs.add("-jvm-default=no-compatibility")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
    options.encoding = "UTF-8"
}
tasks.named<Jar>("jar") {
    manifest.attributes["Multi-Release"] = "true"
}

val hookHelper = files("libs/spw-hook-helper-1.21.0-dev25-r1.jar")

dependencies {
    compileOnly(libs.spw.workshop.api)
    compileOnly(libs.pf4j)
    annotationProcessor(libs.pf4j)
    compileOnly(kotlin("stdlib"))
    compileOnly(hookHelper)
    compileOnly("org.jetbrains.compose.desktop:desktop:1.13.0")
    compileOnly(libs.salt.ui)
    implementation(libs.graal.polyglot)
    implementation(libs.graaljs)
    implementation(libs.gson)
    implementation(libs.sqlite.jdbc)
    testImplementation(libs.spw.workshop.api)
    testImplementation(hookHelper)
    testImplementation(libs.junit.jupiter)
    testImplementation(kotlin("stdlib"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")
}

tasks.test {
    useJUnitPlatform()
}

spmod {
    PluginClass = "com.lxs4spw.lx.LxPlugin"
    PluginId = "com.lxs4spw.lx.source"
    PluginName = "LX Music 音源桥"
    PluginDescription = "在 SPW 主窗口内载入 LX Music 自定义音源，搜索、播放、下载并映射音乐库曲目"
    PluginVersion = project.version.toString()
    PluginProvider = "Lxs4Spw"
    PluginHasConfig = true
    PluginPermissions = listOf(
        com.xuncorp.spw.workshop.gradle.PluginPermission.CLASS_TRANSFORM,
        com.xuncorp.spw.workshop.gradle.PluginPermission.LIBRARY_READ
    )
    PluginOpenSourceUrl = "https://github.com/Yumu-banxia/spw-lx-music-source"
}

tasks.named<Zip>("plugin") {
    from("LICENSE")
    from("THIRD_PARTY_NOTICES.md")
    into("classes") {
        from(zipTree(hookHelper.singleFile)) {
            include(
                "io/github/gaboron/spwhooks/Members.class",
                "io/github/gaboron/spwhooks/navigation/HostBytecodeIndex*.class",
                "io/github/gaboron/spwhooks/navigation/HostUiDiscovery*.class",
                "META-INF/spw-hook-helper.kotlin_module",
            )
        }
    }
}
