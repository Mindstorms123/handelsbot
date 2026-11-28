// Handelslogik ohne Android-Abhängigkeiten: wird von der App und vom Rückblick-Test genutzt.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation(kotlin("test"))
}

application {
    mainClass.set("app.handelsbot.engine.BacktestMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir.parentFile // ~/scalable-bot, dort liegt data/
}

tasks.test { useJUnitPlatform() }
