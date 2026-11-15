pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "mlbb-coach"
// -PcoreOnly skips the Android module (lets recommender tests run with only a JDK, e.g. in CI)
if (!providers.gradleProperty("coreOnly").isPresent) include(":app")
// Pure-Kotlin module: data models + recommender. No Android dependencies, so its unit tests
// run on a plain JVM. Lives inside /app to keep the layout from CLAUDE.md.
include(":core")
project(":core").projectDir = file("app/core")
