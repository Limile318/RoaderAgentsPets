plugins {
    `java-library`
}

dependencies {
    api(project(":core"))
    api("net.java.dev.jna:jna:5.14.0")
    testImplementation(platform("org.junit:junit-bom:5.11.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
