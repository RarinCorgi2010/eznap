plugins {
    kotlin("jvm") version "1.9.23"
    // Bản kế thừa của com.github.johnrengelman.shadow 8.1.1 — hỗ trợ bytecode Java 21 (Paper 1.20.6+ yêu cầu)
    id("com.gradleup.shadow") version "8.3.6"
}

group = "net.ezpay"
version = "1.3.0"

// Có thể build/test với Paper API mới mà không phải sửa source:
//   gradlew build -PpaperApiVersion=1.21.11-R0.1-SNAPSHOT
// Các fork Paper (Purpur, Leaf và Folia) dùng cùng API artifact này.
val paperApiVersion = providers.gradleProperty("paperApiVersion")
    .orElse("1.21.11-R0.1-SNAPSHOT")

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
    maven("https://repo.nightexpressdev.com/releases")  // ExcellentEconomy API
}

dependencies {
    // 1.21.11: khớp Leaf/Paper mới nhất + Dialog API (MC 1.21.6+).
    // Plugin vẫn chạy Paper/Purpur/Leaf/Folia 1.20+ nhờ DialogSupport lazy-load.
    compileOnly("io.papermc.paper:paper-api:${paperApiVersion.get()}")
    compileOnly("me.clip:placeholderapi:2.11.6")
    compileOnly("org.black_ixx:playerpoints:3.2.7")
    compileOnly("su.nightexpress.excellenteconomy:ExcellentEconomy:2.8.0")  // ExcellentEconomy API mới
    // Check phiên bản client của player để fallback dialog → GUI cho client cũ
    compileOnly("com.viaversion:viaversion-api:5.0.0")
    // Nhận diện player Bedrock/PE + gửi form native (menu, ô nhập seri/pin)
    compileOnly("org.geysermc.floodgate:api:2.2.4-SNAPSHOT")
    compileOnly("org.jetbrains.kotlin:kotlin-stdlib:1.9.23")

    // Loaded by Paper's plugin library loader (declared in plugin.yml), not shaded.
    compileOnly("com.zaxxer:HikariCP:5.1.0")
    compileOnly("org.slf4j:slf4j-simple:2.0.13")
    compileOnly("com.h2database:h2:2.2.224")
    // 1.10.13-SNAPSHOT: Wrapper1_21_R7 cho MC 1.21.11 (Leaf/Paper)
    implementation("net.wesjd:anvilgui:1.10.13-SNAPSHOT")
    compileOnly("org.json:json:20240303")
    compileOnly("net.dv8tion:JDA:5.2.2") {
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

configurations.runtimeClasspath {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
}

tasks.shadowJar {
    mergeServiceFiles()
    relocate("net.wesjd.anvilgui", "net.ezpay.libs.anvilgui")
    archiveClassifier.set("")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
