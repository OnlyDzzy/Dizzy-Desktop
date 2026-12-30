plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
}

val waylandSources = rootProject.layout.projectDirectory.dir("native/wayland")
val waylandBuild = layout.buildDirectory.dir("wayland")
val waylandJni = waylandBuild.map { it.dir("jniLibs") }
val waylandAssets = waylandBuild.map { it.dir("assets") }
val buildWayland by tasks.registering(Exec::class) {
    val cargo = providers.environmentVariable("DIZZY_CARGO").orElse("cargo")
    val linker = providers.environmentVariable("DIZZY_ANDROID_LINKER")
    inputs.dir(waylandSources.dir("src"))
    inputs.file(waylandSources.file("build.rs"))
    inputs.files(waylandSources.file("Cargo.toml"), waylandSources.file("Cargo.lock"))
    inputs.property("cargo", cargo)
    inputs.property("linker", linker.orElse(""))
    outputs.file(waylandJni.map { it.file("arm64-v8a/libdizzy_wayland.so") })
    doFirst {
        val androidLinker = linker.orNull
        require(!androidLinker.isNullOrBlank()) {
            "Set DIZZY_ANDROID_LINKER to the NDK aarch64-linux-android30-clang executable."
        }
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", androidLinker)
        environment("CARGO_TARGET_DIR", waylandBuild.get().dir("cargo").asFile.absolutePath)
        executable = cargo.get()
        args("build", "--lib", "--release", "--locked", "--target", "aarch64-linux-android",
            "--manifest-path", waylandSources.file("Cargo.toml").asFile.absolutePath)
    }
    doLast {
        copy {
            from(waylandBuild.get().file("cargo/aarch64-linux-android/release/libdizzy_wayland.so"))
            into(waylandJni.get().dir("arm64-v8a"))
        }
    }
}

fun registerGame(task: String, arch: String, asset: String) = tasks.register<Exec>(task) {
    val target = "$arch-unknown-linux-musl"
    val cargo = providers.environmentVariable("DIZZY_CARGO").orElse("cargo")
    val manifest = waylandSources.file("Cargo.toml")
    inputs.files(manifest, waylandSources.file("Cargo.lock"), waylandSources.file("src/bin/dizzy-game.rs"))
    outputs.file(waylandAssets.map { it.file(asset) })
    doFirst {
        environment("CARGO_TARGET_DIR", waylandBuild.get().dir("cargo").asFile.absolutePath)
        val compat = if (arch == "x86_64") " --cfg=rustix_use_libc -Clink-arg=--wrap=ppoll" else ""
        environment("CARGO_TARGET_${arch.uppercase()}_UNKNOWN_LINUX_MUSL_RUSTFLAGS", "-Clinker=rust-lld -Clinker-flavor=ld.lld$compat")
        executable = cargo.get()
        args("build", "--bin", "dizzy-game", "--release", "--locked", "--target", target, "--manifest-path", manifest.asFile.absolutePath)
    }
    doLast {
        copy {
            from(waylandBuild.get().file("cargo/$target/release/dizzy-game"))
            into(waylandAssets.get())
            rename { asset }
        }
    }
}
val buildGame = registerGame("buildGame", "aarch64", "dizzy-game")
val buildX86Game = registerGame("buildX86Game", "x86_64", "dizzy-game-x86")

val buildWaylandClient by tasks.registering(Exec::class) {
    val cargo = providers.environmentVariable("DIZZY_CARGO").orElse("cargo")
    val manifest = waylandSources.file("Cargo.toml")
    inputs.files(manifest, waylandSources.file("Cargo.lock"), waylandSources.file("src/bin/dizzy-window.rs"))
    inputs.property("cargo", cargo)
    outputs.file(waylandAssets.map { it.file("dizzy-window") })
    doFirst {
        environment("CARGO_TARGET_DIR", waylandBuild.get().dir("cargo").asFile.absolutePath)
        environment("CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_RUSTFLAGS", "-Clinker=rust-lld -Clinker-flavor=ld.lld")
        executable = cargo.get()
        args("build", "--bin", "dizzy-window", "--release", "--locked", "--target",
            "aarch64-unknown-linux-musl", "--manifest-path", manifest.asFile.absolutePath)
    }
    doLast {
        copy {
            from(waylandBuild.get().file("cargo/aarch64-unknown-linux-musl/release/dizzy-window"))
            into(waylandAssets.get())
        }
    }
}

android {
    namespace = "dev.onlydzzy.dizzydesktop"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.onlydzzy.dizzydesktop"
        minSdk = 30
        targetSdk = 36
        versionCode = 62
        versionName = "0.1.60"
        buildConfigField("boolean", "TEST_LVP", providers.gradleProperty("dizzyTestLvp").isPresent.toString())
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    sourceSets.getByName("main").jniLibs.srcDir(waylandJni)
    sourceSets.getByName("main").assets.srcDir(waylandAssets)
    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("DIZZY_RELEASE_KEYSTORE")
            val keystorePassword = System.getenv("DIZZY_RELEASE_KEYSTORE_PASSWORD")
            if (!keystorePath.isNullOrBlank() && !keystorePassword.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = "dizzy-desktop"
                keyPassword = keystorePassword
            }
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val browserAssets = layout.buildDirectory.dir("browserAssets")
val buildBrowser by tasks.registering(Exec::class) {
    val script = waylandSources.file("browser.sh")
    inputs.file(script)
    outputs.dir(browserAssets)
    commandLine("bash", script.asFile.absolutePath, browserAssets.get().dir("browser").asFile.absolutePath)
}
android.sourceSets.getByName("main").assets.srcDir(browserAssets)
tasks.named("preBuild") { dependsOn(buildWayland, buildWaylandClient, buildGame, buildX86Game, buildBrowser) }

kotlin { jvmToolchain(17) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
}

val firefoxAssets = layout.buildDirectory.dir("foxAssets")
val packageFirefox by tasks.registering(Exec::class) {
    val source = rootProject.file("native/firefox")
    inputs.files(source.resolve("package.py"), source.resolve("packages.lock"))
    outputs.file(firefoxAssets.map { it.file("firefox.tgz") })
    commandLine("python3", source.resolve("package.py"), rootProject.file(".tooling/fox/deb"),
        firefoxAssets.get().file("firefox.tgz").asFile)
}
android.sourceSets.getByName("main").assets.srcDir(firefoxAssets)
android.androidResources.noCompress.add("tgz")
val packageAudio by tasks.registering(Exec::class) {
    val source = rootProject.file("native/firefox")
    inputs.files(source.resolve("package.py"), source.resolve("audio.lock"))
    val archive = firefoxAssets.get().file("audio.tgz").asFile
    outputs.file(archive)
    commandLine("python3", source.resolve("package.py"), rootProject.file(".tooling/fox/deb"), archive)
}
tasks.named("preBuild") { dependsOn(packageFirefox, packageAudio) }

val packageGpu by tasks.registering(Exec::class) {
    val source = rootProject.file("native/firefox")
    val linker = providers.environmentVariable("DIZZY_ANDROID_LINKER")
    val testLvp = providers.gradleProperty("dizzyTestLvp").isPresent
    inputs.property("linker", linker)
    inputs.property("testLvp", testLvp)
    inputs.files(source.resolve("gpu.py"), source.resolve("gpu.lock"), source.resolve("gpu-probe.c"),
        source.resolve("gpu-window.c"))
    val archive = firefoxAssets.get().file("gpu.tgz").asFile
    outputs.files(archive, archive.resolveSibling("gpu-window-arm64"), archive.resolveSibling("gpu-window-x64"))
    commandLine("python3", source.resolve("gpu.py"), rootProject.file(".tooling/fox/deb"), archive)
    if (testLvp) args("--test-lvp")
}
tasks.named("preBuild") { dependsOn(packageGpu) }

val buildX86Probe by tasks.registering(Exec::class) {
    val source = rootProject.file("native/gaming/probe.S")
    val output = waylandAssets.get().file("dizzy-x86-probe").asFile
    val linker = providers.environmentVariable("DIZZY_ANDROID_LINKER")
    inputs.file(source)
    inputs.property("linker", linker)
    outputs.file(output)
    doFirst {
        output.parentFile.mkdirs()
        commandLine(File(linker.get()).resolveSibling("clang"), "--target=x86_64-linux-gnu",
            "-nostdlib", "-static", "-fuse-ld=lld", source, "-o", output)
    }
}
tasks.named("preBuild") { dependsOn(buildX86Probe) }

val buildWineMemory by tasks.registering(Exec::class) {
    val source = rootProject.file("native/gaming/wine-memory.c")
    val output = waylandAssets.get().file("wine-memory.so").asFile
    val linker = providers.environmentVariable("DIZZY_ANDROID_LINKER")
    inputs.file(source)
    inputs.property("linker", linker)
    outputs.file(output)
    doFirst {
        output.parentFile.mkdirs()
        commandLine(File(linker.get()).resolveSibling("clang"), "--target=x86_64-linux-gnu",
            "-nostdlib", "-shared", "-fPIC", "-O2", "-fuse-ld=lld", source, "-o", output)
    }
}
tasks.named("preBuild") { dependsOn(buildWineMemory) }

val buildSteamIpc by tasks.registering(Exec::class) {
    val source = rootProject.file("native/gaming/steam-ipc.c")
    val output = waylandAssets.get().file("steam-ipc.so").asFile
    val linker = providers.environmentVariable("DIZZY_ANDROID_LINKER")
    inputs.file(source)
    inputs.property("linker", linker)
    outputs.file(output)
    doFirst {
        output.parentFile.mkdirs()
        commandLine(File(linker.get()).resolveSibling("clang"), "--target=i386-linux-gnu",
            "-nostdlib", "-shared", "-fPIC", "-O2", "-fuse-ld=lld", source, "-o", output)
    }
}
tasks.named("preBuild") { dependsOn(buildSteamIpc) }

val buildSteamThreads by tasks.registering(Exec::class) {
    val source = rootProject.file("native/gaming/steam-threads.c")
    val output = waylandAssets.get().file("steam-threads.so").asFile
    val linker = providers.environmentVariable("DIZZY_ANDROID_LINKER")
    val ipc = rootProject.file("native/gaming/steam-ipc.c")
    inputs.files(source, ipc)
    inputs.property("linker", linker)
    outputs.file(output)
    doFirst {
        output.parentFile.mkdirs()
        commandLine(File(linker.get()).resolveSibling("clang"), "--target=x86_64-linux-gnu",
            "-nostdlib", "-shared", "-fPIC", "-O2", "-fuse-ld=lld", source, ipc, "-o", output)
    }
}
tasks.named("preBuild") { dependsOn(buildSteamThreads) }

val buildSteamArm by tasks.registering(Exec::class) {
    val source = rootProject.file("native/gaming/steam-threads.c")
    val output = waylandAssets.get().file("steam-arm.so").asFile
    val linker = providers.environmentVariable("DIZZY_ANDROID_LINKER")
    val ipc = rootProject.file("native/gaming/steam-ipc.c")
    inputs.files(source, ipc)
    inputs.property("linker", linker)
    outputs.file(output)
    doFirst {
        output.parentFile.mkdirs()
        commandLine(File(linker.get()).resolveSibling("clang"), "--target=aarch64-linux-gnu",
            "-nostdlib", "-shared", "-fPIC", "-O2", "-fuse-ld=lld", source, ipc, "-o", output)
    }
}
tasks.named("preBuild") { dependsOn(buildSteamArm) }

val buildStar by tasks.registering(Exec::class) {
    val script = rootProject.file("native/gaming/build-star.sh")
    val output = waylandAssets.get().file("star.exe").asFile
    inputs.files(script, script.resolveSibling("star.c"))
    inputs.property("linker", providers.environmentVariable("DIZZY_ANDROID_LINKER"))
    outputs.file(output)
    commandLine("sh", script, output)
}
tasks.named("preBuild") { dependsOn(buildStar) }
