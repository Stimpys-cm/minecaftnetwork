plugins {
    id("com.gradleup.shadow") version "9.2.2"
}

repositories {
    // Floodgate API (formularios de Bedrock para amigos y party).
    maven("https://repo.opencollab.dev/main/")
}

dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    annotationProcessor("com.velocitypowered:velocity-api:4.3.1")
    compileOnly("net.luckperms:api:5.5")
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.6")
}

tasks.shadowJar {
    archiveFileName.set("NetworkCore-Velocity.jar")
    relocate("org.mariadb.jdbc", "com.minecaftnetwork.core.libs.mariadb")
    mergeServiceFiles()
    // El driver trae dependencias opcionales que no usamos.
    dependencies {
        exclude(dependency("com.github.waffle:.*"))
        exclude(dependency("net.java.dev.jna:.*"))
    }
}

tasks.jar {
    archiveClassifier.set("plain")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
