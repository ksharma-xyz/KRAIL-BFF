// Build-only: keeps libraries pulled in by the Ktor plugin (Shadow, Jib) current.
// Nothing here reaches the server. Drop an entry once the plugin asks for the same or newer.
buildscript {
    dependencies {
        classpath(platform("com.fasterxml.jackson:jackson-bom:2.21.10"))
        constraints {
            classpath("com.google.guava:guava:33.8.0-jre")
            classpath("org.apache.logging.log4j:log4j-api:2.25.6")
            classpath("org.apache.logging.log4j:log4j-core:2.25.6")
            classpath("org.codehaus.plexus:plexus-utils:4.0.3")
        }
    }
}

plugins {
    kotlin("jvm") version "2.4.21" apply false
    kotlin("multiplatform") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
    id("io.ktor.plugin") version "3.6.3" apply false
}

subprojects {
    group = "app.krail.bff"
    version = "0.0.1"
}
