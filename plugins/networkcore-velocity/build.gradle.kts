dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    annotationProcessor("com.velocitypowered:velocity-api:4.3.1")
    compileOnly("net.luckperms:api:5.5")
}

tasks.jar {
    archiveFileName.set("NetworkCore-Velocity.jar")
}
