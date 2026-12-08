plugins {
    id("java-library")
    id("xyz.jpenilla.run-paper") version "3.0.2"
}

// ── 대상 서버 버전 ─────────────────────────────────────────────
// 기본은 Paper 26.3 입니다. 1.21.11용으로 빌드하려면:
//   ./gradlew build -PmcTarget=1.21.11
// 결과물: 26.3 → DF_Plugin-<버전>.jar / 1.21.11 → DF_Plugin-<버전>-1.21.11.jar
val mcTarget = (findProperty("mcTarget") as String?) ?: "26.3"
val legacy121 = mcTarget.startsWith("1.21")

val paperApi = if (legacy121) "io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT" else "io.papermc.paper:paper-api:26.3.build.273-stable"
val javaVersion = if (legacy121) 21 else 25
val pluginApiVersion = if (legacy121) "1.21" else "26.3"
val jarSuffix = if (legacy121) "-1.21.11" else ""

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly(paperApi)
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
}

tasks {
    runServer {
        // Configure the Minecraft version for our task.
        // This is the only required configuration besides applying the plugin.
        // Your plugin's jar (or shadowJar if present) will be used automatically.
        minecraftVersion(if (legacy121) "1.21.11" else "26.3")
        jvmArgs("-Xms2G", "-Xmx2G", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
    }

    jar {
        // 결과물 이름: DF_Plugin-4.5.jar (26.3) / DF_Plugin-4.5-1.21.11.jar (1.21.11)
        archiveFileName.set("DF_Plugin-${project.version}${jarSuffix}.jar")
    }

    processResources {
        // plugin.yml 의 api-version 을 대상 버전에 맞춥니다.
        inputs.property("pluginApiVersion", pluginApiVersion)
        filesMatching("plugin.yml") {
            filter { line -> line.replace("@API_VERSION@", pluginApiVersion) }
        }
    }
}
