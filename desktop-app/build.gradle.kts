plugins {
    application
}

dependencies {
    implementation(project(":core"))
    implementation(project(":connectors"))
    implementation(project(":storage-sqlite"))
    implementation(project(":ipc-win"))
    implementation("org.xerial:sqlite-jdbc:3.46.0.0")
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("net.java.dev.jna:jna-platform:5.14.0")
    implementation("org.openjfx:javafx-base:21.0.5:win")
    implementation("org.openjfx:javafx-graphics:21.0.5:win")
    implementation("org.openjfx:javafx-controls:21.0.5:win")

    testImplementation(project(":ipc-win"))
    testImplementation(platform("org.junit:junit-bom:5.11.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass.set("com.roaderagent.app.AppMain")
}

/**
 * Ships the fixed product icon inside the desktop jar. The tray and every visible JavaFX window
 * read /icons/amiya-app.png from the classpath, so a clean install never depends on the
 * repository assets directory.
 */
val appIconPng = rootProject.layout.projectDirectory.file("assets/icons/amiya-app.png")

tasks.named<ProcessResources>("processResources") {
    dependsOn(rootProject.tasks.named("verifyAppIcons"))
    from(appIconPng) {
        into("icons")
    }
}

val fatJar by tasks.registering(Jar::class) {
    archiveBaseName.set("roaderagent-desktop")
    archiveVersion.set("")
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes["Main-Class"] = "com.roaderagent.app.AppMain"
    }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class")
}

tasks.assemble {
    dependsOn(fatJar)
}
