rootProject.name = "service-monitor-dashboard"

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files("../../backend/gradle/libs.versions.toml")) }
    }
}
