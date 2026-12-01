plugins {
    base
}

allprojects {
    group = "com.roaderagent"
    version = "1.0.0"
}

val productVersion = "0.4.0"

subprojects {
    apply(plugin = "java")

    repositories {
        mavenCentral()
    }

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        // A normal JDK has lib/ct.sym and uses --release for a strict API boundary. Some
        // stripped runtimes only contain lib/modules; fall back to source/target so local
        // packaging still works without weakening a full-JDK build.
        if (java.io.File(System.getProperty("java.home"), "lib/ct.sym").isFile) {
            options.release.set(21)
        } else {
            sourceCompatibility = JavaVersion.VERSION_21.toString()
            targetCompatibility = JavaVersion.VERSION_21.toString()
        }
        options.compilerArgs.add("-Xlint:all,-serial,-processing")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        systemProperty("java.awt.headless", "true")
        testLogging {
            events("passed", "failed", "skipped")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    tasks.withType<Jar>().configureEach {
        manifest {
            attributes["Implementation-Title"] = project.name
            attributes["Implementation-Version"] = project.version
        }
    }
}

val iconDir = layout.projectDirectory.dir("assets/icons")
val icoFile = iconDir.file("amiya-app.ico")
val pngFile = iconDir.file("amiya-app.png")

/**
 * Verifies that the delivered icon pair is present and structurally valid before any package
 * step consumes it. A broken or missing icon must fail the build instead of silently shipping
 * the platform default.
 */
val verifyAppIcons by tasks.registering {
    inputs.files(icoFile, pngFile)
    doLast {
        val ico = icoFile.asFile
        val png = pngFile.asFile
        check(ico.isFile) { "missing app icon: ${ico.absolutePath}" }
        check(png.isFile) { "missing app icon: ${png.absolutePath}" }
        val pngBytes = png.readBytes()
        val pngSignature = intArrayOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        check(pngBytes.size > 8) { "PNG icon is truncated" }
        for (index in pngSignature.indices) {
            check((pngBytes[index].toInt() and 0xFF) == pngSignature[index]) {
                "PNG icon has an invalid signature"
            }
        }
        val icoBytes = ico.readBytes()
        check(icoBytes.size > 6) { "ICO icon is truncated" }
        val type = (icoBytes[2].toInt() and 0xFF) or ((icoBytes[3].toInt() and 0xFF) shl 8)
        val count = (icoBytes[4].toInt() and 0xFF) or ((icoBytes[5].toInt() and 0xFF) shl 8)
        check(type == 1) { "ICO icon is not an icon file" }
        check(count >= 9) { "ICO icon must contain at least 9 image layers, found $count" }
    }
}

val cleanDist by tasks.registering(Delete::class) {
    delete(layout.buildDirectory.dir("dist"))
    delete(layout.buildDirectory.dir("jpackage-input"))
}

/**
 * Builds the self-contained Windows GUI app image with jpackage. The three fat jars stay
 * adjacent inside app/ so the main process can resolve the renderer and hook bridge from the
 * packaged runtime; the runtime keeps native commands so those child JVMs can start.
 */
val jpackageImage by tasks.registering(Exec::class) {
    dependsOn(
        cleanDist,
        verifyAppIcons,
        ":desktop-app:fatJar",
        ":pet-renderer:fatJar",
        ":hook-bridge:fatJar"
    )
    val staging = layout.buildDirectory.dir("jpackage-input")
    val output = layout.buildDirectory.dir("dist")
    val javaHome = java.io.File(System.getProperty("java.home"))
    doFirst {
        val stagingDir = staging.get().asFile
        stagingDir.mkdirs()
        copy {
            from(project(":desktop-app").layout.buildDirectory.dir("libs")) {
                include("roaderagent-desktop-all.jar")
            }
            from(project(":pet-renderer").layout.buildDirectory.dir("libs")) {
                include("roaderagent-pet-renderer-all.jar")
            }
            from(project(":hook-bridge").layout.buildDirectory.dir("libs")) {
                include("roaderagent-hook-bridge-all.jar")
            }
            into(stagingDir)
        }
    }
    executable = javaHome.resolve("bin/jpackage.exe").absolutePath
    args = listOf(
        "--type", "app-image",
        "--name", "RoaderAgent",
        "--app-version", productVersion,
        "--vendor", "RoaderAgent",
        "--input", staging.get().asFile.absolutePath,
        "--main-jar", "roaderagent-desktop-all.jar",
        "--main-class", "com.roaderagent.app.AppMain",
        "--icon", icoFile.asFile.absolutePath,
        "--dest", output.get().asFile.absolutePath,
        "--add-modules",
        "java.base,java.desktop,java.logging,java.management,java.naming,java.prefs," +
            "java.scripting,java.security.jgss,java.sql,java.xml,java.net.http," +
            "jdk.crypto.ec,jdk.localedata,jdk.unsupported,jdk.zipfs",
        // The default jlink options strip native commands (java.exe/javaw.exe). The renderer
        // and the hook bridge must be able to start from the same packaged runtime.
        "--jlink-options", "--strip-debug --no-man-pages --no-header-files",
        "--java-options", "-Dfile.encoding=UTF-8",
        "--java-options", "-Xshare:off"
    )
}

tasks.register<Copy>("dist") {
    dependsOn(
        cleanDist,
        jpackageImage
    )
    into(layout.buildDirectory.dir("dist"))
    from(project(":desktop-app").layout.buildDirectory.dir("libs")) {
        include("roaderagent-desktop-all.jar")
        rename { "roaderagent-desktop-all.jar" }
    }
    from(project(":pet-renderer").layout.buildDirectory.dir("libs")) {
        include("roaderagent-pet-renderer-all.jar")
    }
    from(project(":hook-bridge").layout.buildDirectory.dir("libs")) {
        include("roaderagent-hook-bridge-all.jar")
    }
    from("scripts") {
        include("*.bat")
    }
    from("scripts/tools") {
        into("tools")
    }
    from("README.md")
    from("docs") {
        into("docs")
    }
}
