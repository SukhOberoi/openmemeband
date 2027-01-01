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
        // The Google Home APIs SDK, when someone has put it here (docs/google-home.md). It's only
        // given out to signed-in developers, so it's never committed.
        if (file("homeapis-sdk").isDirectory) maven { url = uri("homeapis-sdk") }
    }
}

rootProject.name = "openmemeband"

include(":app")
include(":protocol")
