plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

repositories { mavenCentral() }
kotlin { jvmToolchain(23) }

dependencies {
    implementation(libs.jackson.module.kotlin)
    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation(libs.kotlin.test.junit5)
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly(libs.junit.platform.launcher)
}

application { mainClass = "com.example.servicemonitor.dashboard.MainKt" }

tasks.named<JavaExec>("run") { args(projectDir.absolutePath) }

tasks.test {
    useJUnitPlatform()
    systemProperty("dashboard.directory", projectDir.absolutePath)
}
