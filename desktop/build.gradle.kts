plugins {
    `java-library`
    java
    application
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(26))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":core"))
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")
    implementation(libs.slf4j.api)
    runtimeOnly(libs.slf4j.simple)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

val encodingJvmArgs = listOf(
    "--enable-native-access=ALL-UNNAMED",
    "-Dfile.encoding=UTF-8",
    "-Dstdout.encoding=UTF-8",
    "-Dstderr.encoding=UTF-8",
    "-Dstdin.encoding=UTF-8"
)

tasks.test {
    useJUnitPlatform()
}

application {
    mainClass.set("app.DesktopApp")
    applicationDefaultJvmArgs = encodingJvmArgs
}

tasks.named<JavaExec>("run") {
    standardInput = System.`in`
}

tasks.register<JavaExec>("runConsole") {
    group = "application"
    description = "Запуск консольного интерфейса Task Manager"
    mainClass.set("app.ConsoleApp")
    classpath = sourceSets["main"].runtimeClasspath
    standardInput = System.`in`
    jvmArgs = encodingJvmArgs
}

tasks.register<JavaExec>("seedDemo") {
    group = "application"
    description = "Создать/пересоздать демонстрационные деревья «Моя жизнь» в рабочей tasks.db"
    mainClass.set("app.DemoLifeSeeder")
    classpath = sourceSets["main"].runtimeClasspath
    workingDir = rootProject.projectDir
    jvmArgs = encodingJvmArgs
}
