plugins {
    id("com.gradleup.shadow") version "9.2.2"
}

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
    // Botanic Core: MariaDB (va dentro del jar, en otro paquete para no chocar con otros plugins).
    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.6")
    // Capa de datos (T0.4): pool de conexiones y migraciones versionadas. Van dentro del jar, reubicadas.
    implementation("com.zaxxer:HikariCP:7.1.0") {
        exclude(group = "org.slf4j")   // Paper ya trae SLF4J
    }
    implementation("org.flywaydb:flyway-core:13.13.0")
    implementation("org.flywaydb:flyway-mysql:13.13.0")   // MariaDB está en este módulo

    // Pruebas (T0.3): JUnit 5, solo en tests; no va dentro del jar.
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    // En el log del CI se ve cada prueba (y si la de MariaDB se saltó).
    testLogging {
        events("passed", "skipped", "failed")
    }
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("plugin.yml") { expand(props) }
}

tasks.shadowJar {
    archiveFileName.set("NetworkSurvival.jar")
    relocate("org.mariadb.jdbc", "com.minecaftnetwork.survival.libs.mariadb")
    relocate("com.zaxxer.hikari", "com.minecaftnetwork.survival.libs.hikari")
    relocate("org.flywaydb", "com.minecaftnetwork.survival.libs.flywaydb")
    mergeServiceFiles()
    // Shadow 9 descarta por defecto los archivos repetidos antes de unirlos: sin esto, META-INF/services de
    // flyway-core se pierde (queda solo el de flyway-mysql) y Flyway falla con NullPointerException al arrancar.
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    // El driver trae dependencias opcionales que no usamos.
    dependencies {
        exclude(dependency("com.github.waffle:.*"))
        exclude(dependency("net.java.dev.jna:.*"))
        exclude(dependency("org.projectlombok:.*"))
        exclude(dependency("org.jetbrains:annotations"))
    }
}

tasks.jar {
    archiveClassifier.set("plain")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
