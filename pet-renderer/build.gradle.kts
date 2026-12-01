plugins {
    java
}

dependencies {
    implementation(project(":core"))
    implementation("org.openjfx:javafx-base:21.0.5:win")
    implementation("org.openjfx:javafx-graphics:21.0.5:win")
    implementation("org.openjfx:javafx-controls:21.0.5:win")
    implementation("net.java.dev.jna:jna:5.14.0")

    testImplementation(platform("org.junit:junit-bom:5.11.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

/**
 * The transparent pet window also carries the fixed product icon, so the app image and every
 * JavaFX surface agree. The animated avatar resource remains independent.
 */
tasks.named<ProcessResources>("processResources") {
    dependsOn(rootProject.tasks.named("verifyAppIcons"))
    from(rootProject.layout.projectDirectory.file("assets/icons/amiya-app.png")) {
        into("icons")
    }
}

val fatJar by tasks.registering(Jar::class) {    archiveBaseName.set("roaderagent-pet-renderer")
    archiveVersion.set("")
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes["Main-Class"] = "com.roaderagent.renderer.PetRendererMain"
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
