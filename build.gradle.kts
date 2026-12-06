plugins {
    java
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

group = "dev.fosse"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.opencollab.dev/main/")
    maven("https://repo.codemc.io/repository/creatorfromhell/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    compileOnly("net.luckperms:api:5.5")
    compileOnly("net.milkbowl.vault:VaultUnlockedAPI:2.20")

    testImplementation("io.papermc.paper:paper-api:26.3.build.273-stable")
    testImplementation("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    testImplementation("net.luckperms:api:5.5")
    testImplementation("net.milkbowl.vault:VaultUnlockedAPI:2.20")
    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v26.3:4.130.1")
    testImplementation("org.xerial:sqlite-jdbc:3.49.1.0")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    // Read at configuration time: touching Task.project while the task runs is deprecated.
    val pluginVersion = project.version.toString()
    inputs.property("version", pluginVersion)
    filesMatching("plugin.yml") {
        expand("version" to pluginVersion)
    }
}

tasks.test {
    useJUnitPlatform()
    // MockBukkit's byte-buddy and the SQLite driver use JDK features that print warnings on every run;
    // allow them explicitly so the test output stays readable.
    jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
    // A skipped test is a test that silently stopped guarding anything: fail the build instead.
    addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) {}
        override fun beforeTest(testDescriptor: TestDescriptor) {}
        override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {}
        override fun afterSuite(suite: TestDescriptor, result: TestResult) {
            if (suite.parent == null && result.skippedTestCount > 0) {
                throw GradleException("${result.skippedTestCount} test(s) were skipped; every test must run")
            }
        }
    })
}

tasks.runServer {
    minecraftVersion("26.3")
}
