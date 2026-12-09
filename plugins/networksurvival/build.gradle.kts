repositories {
    // Floodgate API (formularios de Bedrock).
    maven("https://repo.opencollab.dev/main/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.1.2.build.74-stable")
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    // Economía de EssentialsX a través de VaultUnlocked (API de Vault).
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") {
        isTransitive = false
    }
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("plugin.yml") { expand(props) }
}

tasks.jar {
    archiveFileName.set("NetworkSurvival.jar")
}
