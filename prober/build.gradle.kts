plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

repositories { mavenCentral() }
kotlin { jvmToolchain(23) }

dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:${libs.versions.spring.boot.get()}"))
    implementation(libs.jackson.module.kotlin)
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    implementation(libs.micrometer.registry.prometheus)
    testImplementation(libs.kotlin.test.junit5)
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly(libs.junit.platform.launcher)
}

application { mainClass = "com.example.servicemonitor.prober.MainKt" }
tasks.test {
    useJUnitPlatform()
    systemProperty("prober.runtimeClasspath", sourceSets.main.get().runtimeClasspath.asPath)
}
