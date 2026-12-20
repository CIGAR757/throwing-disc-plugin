plugins {
    id("java")
}

group = "com.example"
version = "2.6.16"

// Target Minecraft version: default 1.21.11 (Cigar 5). Build for 26.3 with: ./gradlew build -Pmc=26.3
val mc = (findProperty("mc") as String?) ?: "1.21.11"
val is26 = mc.startsWith("26.")
val paperApi = if (is26) "26.3.build.277-stable" else "1.21.11-R0.1-SNAPSHOT"
val javaRelease = if (is26) 25 else 21 // 26.x servers need Java 25; 1.21.11 runs Java 21

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperApi")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(javaRelease)
}

tasks.processResources {
    inputs.property("version", project.version)
    inputs.property("mc", mc)
    filesMatching("plugin.yml") { expand("version" to project.version, "apiVersion" to mc) }
}

tasks.jar {
    archiveFileName.set(if (is26) "throwing-disc-paper-${project.version}-mc$mc.jar"
                        else "throwing-disc-paper-${project.version}.jar")
}
