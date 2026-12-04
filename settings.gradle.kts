pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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
            url = uri("https://jitpack.io")
            content {
                includeGroup("com.github.TeamNewPipe")
            }
        }
    }
}

// NewPipe Extractor builds from the vendored copy in ./newpipe-extractor
includeBuild("newpipe-extractor") {
    dependencySubstitution {
        substitute(module("net.newpipe:extractor")).using(project(":extractor"))
    }
}

rootProject.name = "TestTube"
include(":app")
// records the startup profile on a phone (BUILD.sh --profile); never part of the APK
include(":baselineprofile")
