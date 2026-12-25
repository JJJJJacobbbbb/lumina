pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "LuminaLearn"
include(":app")
include(":core-design")
include(":core-data")
include(":core-llm")
include(":core-genui")
include(":feature-chat")
include(":feature-overlay")
