pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); maven("https://repo1.maven.org/maven2"); mavenCentral() } }
rootProject.name = "IPTV-TV"
include(":app")
include(":preview")
