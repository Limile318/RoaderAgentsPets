plugins {
    java
}

dependencies {
    implementation(project(":core"))
    implementation(project(":connectors"))
    implementation(project(":storage-sqlite"))
    implementation(project(":hook-bridge"))
    implementation(project(":desktop-app"))
    implementation(project(":ipc-win"))

    testImplementation(platform("org.junit:junit-bom:5.11.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    // The acceptance test writes a fresh latency/loss report on every run.
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }
}
