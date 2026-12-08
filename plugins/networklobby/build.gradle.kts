repositories {
    // Floodgate API (formularios de Bedrock).
    maven("https://repo.opencollab.dev/main/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.1.2.build.74-stable")
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    // Prefijo del rango en el perfil (solo si LuckPerms está instalado en el lobby).
    compileOnly("net.luckperms:api:5.5")
    // Placeholders %lobby_...% para el scoreboard de TAB (solo si PlaceholderAPI está instalado).
    compileOnly("me.clip:placeholderapi:2.11.6")
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("plugin.yml") { expand(props) }
}

tasks.jar {
    archiveFileName.set("NetworkLobby.jar")
}
