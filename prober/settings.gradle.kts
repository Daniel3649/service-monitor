rootProject.name = "service-monitor-business-prober"

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files("../backend/gradle/libs.versions.toml")) }
    }
}
