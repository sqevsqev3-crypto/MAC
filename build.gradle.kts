plugins {
    java
}

group = "com.example"
version = "2.0.0"

repositories {
    // PaperMC 공식 Maven 저장소
    maven(url = "https://repo.papermc.io/repository/maven-public/") {
        name = "papermc"
    }
    // VaultAPI 저장소 (JitPack)
    maven(url = "https://jitpack.io") {
        name = "jitpack"
    }
}

dependencies {
    // Paper 26.3 최신 API 빌드 자동 참조 (특정 빌드로 고정하려면 26.3.build.277-stable 처럼 지정 가능)
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    // Vault / VaultUnlocked 공용 API (구버전 org.bukkit 충돌 방지)
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") {
        exclude(group = "org.bukkit", module = "bukkit")
    }
}

java {
    // Paper 26.3은 Java 25 툴체인을 사용합니다.
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile> {
    // Windows 환경에서도 한글 주석/문자열이 깨지지 않도록 UTF-8 고정
    options.encoding = "UTF-8"
}

tasks.processResources {
    filteringCharset = "UTF-8"
    // plugin.yml 내부의 ${version} 값을 Gradle version으로 자동 치환
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}
