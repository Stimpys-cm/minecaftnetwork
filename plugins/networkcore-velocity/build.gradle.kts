plugins {
    id("com.gradleup.shadow") version "9.2.2"
}

dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    annotationProcessor("com.velocitypowered:velocity-api:4.3.1")
    compileOnly("net.luckperms:api:5.5")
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
