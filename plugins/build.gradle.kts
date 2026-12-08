plugins {
    java
}

allprojects {
    group = "com.minecaftnetwork"
    version = "1.0.0"
}

subprojects {
    apply(plugin = "java")

    repositories {
        // El repositorio de PaperMC también sirve las librerías de Maven Central.
        maven("https://repo.papermc.io/repository/maven-public/")
        mavenCentral()
        maven("https://repo.extendedclip.com/releases/")
        maven("https://jitpack.io")
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(25)
        options.compilerArgs.add("-Xlint:deprecation")
    }

    tasks.withType<ProcessResources>().configureEach {
        filteringCharset = "UTF-8"
    }
}
