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
        maven {
            url = uri("${System.getProperty("user.home")}/.local/share/newpipe-maven")
            content { includeGroup("com.github.TeamNewPipe") }
        }
        maven {
            url = uri("https://jitpack.io")
            content { includeGroup("com.github.TeamNewPipe") }
        }
    }
}

rootProject.name = "LocalTracklist"
include(":app")
include(":benchmark")
include(":baselineprofile")
