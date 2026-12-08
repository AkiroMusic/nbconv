plugins {
    java
    application
}

group = "com.akiromusic"
version = "1.0.0"

repositories {
    mavenCentral()
}

dependencies {
    // Pure-Java LevelDB used to read and rewrite the world database.
    implementation("com.hivemc.leveldb:leveldb:1.0.0")
    implementation("com.hivemc.leveldb:leveldb-api:1.0.0")
    implementation("com.google.guava:guava:33.2.1-jre")

    testImplementation(platform("org.junit:junit-bom:5.10.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    // The LevelDB dependency and the CLI target Java 17+; 21 is used in CI and locally.
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

application {
    mainClass.set("com.akiromusic.nbconv.Main")
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
}

// Produce a self-contained jar so users do not need Gradle to run the tool.
tasks.register<Jar>("fatJar") {
    archiveBaseName.set("nbconv")
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes["Main-Class"] = "com.akiromusic.nbconv.Main"
    }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith("jar") }
            .map { zipTree(it) }
    }) {
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class")
    }
}

tasks.build {
    dependsOn("fatJar")
}
