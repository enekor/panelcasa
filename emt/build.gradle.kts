plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":net"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.register<JavaExec>("smoke") {
    description = "Prueba real contra el servicio de llegadas del CRTM (sin cuenta): -Pstop=<código: 6_72, 8_07901>"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.n3k0chan.panelcasa.emt.SmokeKt")
    args = listOf((project.findProperty("stop") ?: "6_72") as String)
}

tasks.register<JavaExec>("stops") {
    description = "Regenera app/src/main/assets/emt/paradas.txt desde el GTFS de la EMT: -Pzip=/ruta/gtfs_emt.zip"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.n3k0chan.panelcasa.emt.StopsToolKt")
    args = listOf(
        (project.findProperty("zip") ?: "") as String,
        rootProject.file("app/src/main/assets/emt/paradas.txt").path,
    )
}
