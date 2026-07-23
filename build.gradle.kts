plugins {
    kotlin("jvm") version "1.9.23"
    // Bản kế thừa của com.github.johnrengelman.shadow 8.1.1 — hỗ trợ bytecode Java 21 (Paper 1.20.6+ yêu cầu)
    id("com.gradleup.shadow") version "8.3.6"
}

group = "net.ezpay"
version = "1.2.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
    maven("https://repo.rosewooddev.io/repository/public/")
    maven("https://repo.codemc.io/repository/maven-snapshots/")
    maven("https://mvn.wesjd.net/")  // AnvilGUI (repo mới từ 1.10.11-SNAPSHOT)
    maven("https://repo.viaversion.com")
    maven("https://repo.opencollab.dev/main/")  // Floodgate/Geyser (hỗ trợ người chơi Bedrock/PE)
    maven("https://jitpack.io")
}

dependencies {
    // 1.21.8 để có Dialog API (MC 1.21.6+); plugin vẫn chạy trên 1.20.6 vì code dialog chỉ load khi server hỗ trợ
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    compileOnly("me.clip:placeholderapi:2.11.6")
    compileOnly("org.black_ixx:playerpoints:3.2.7")
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1")
    // Check phiên bản client của player để fallback dialog → GUI cho client cũ
    compileOnly("com.viaversion:viaversion-api:5.0.0")
    // Nhận diện player Bedrock/PE + gửi form native (menu, ô nhập seri/pin)
    compileOnly("org.geysermc.floodgate:api:2.2.4-SNAPSHOT")

    implementation("com.zaxxer:HikariCP:5.1.0")
    implementation("org.slf4j:slf4j-simple:2.0.13")
    implementation("com.h2database:h2:2.2.224")
    // 1.10.13-SNAPSHOT hỗ trợ tới Minecraft 26/26.1 (bản cũ 1.9.3 không mở được anvil trên MC 26)
    implementation("net.wesjd:anvilgui:1.10.13-SNAPSHOT")
    implementation("org.json:json:20240303")
    implementation("net.dv8tion:JDA:5.2.2") {
        exclude(module = "opus-java")
    }

}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

kotlin {
    jvmToolchain(21)
}

tasks.processResources {
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.shadowJar {
    relocate("kotlin", "net.ezpay.libs.kotlin")
    relocate("com.zaxxer.hikari", "net.ezpay.libs.hikari")
    relocate("org.slf4j", "net.ezpay.libs.slf4j")
    relocate("org.h2", "net.ezpay.libs.h2")
    relocate("net.wesjd.anvilgui", "net.ezpay.libs.anvilgui")
    relocate("org.json", "net.ezpay.libs.json")
    relocate("net.dv8tion.jda", "net.ezpay.libs.jda")
    relocate("okhttp3", "net.ezpay.libs.okhttp3")
    relocate("okio", "net.ezpay.libs.okio")
    relocate("org.intellij", "net.ezpay.libs.intellij")
    relocate("org.jetbrains.annotations", "net.ezpay.libs.jbannotations")
    archiveClassifier.set("")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
