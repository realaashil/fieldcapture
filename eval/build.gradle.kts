import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

dependencies {
    implementation(project(":domain"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Same policy as :domain — use the JDK already on PATH (JDK 21), no toolchain download.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
}

application {
    // ./gradlew :eval:run  — runs the offline eval (quality gate + threshold calibration +
    //   projected cost). Add  -Pgemini  to also run REAL Gemini extraction accuracy + latency
    //   (needs gemini_api_key in local.properties or GEMINI_API_KEY in the environment).
    mainClass.set("com.fieldcapture.eval.EvalMainKt")
}

// Surface -Pgemini and the key/model to the eval process.
tasks.named<JavaExec>("run") {
    if (project.hasProperty("gemini")) systemProperty("fieldcapture.gemini", "true")
    val localProps = rootProject.file("local.properties")
    if (localProps.exists()) {
        val p = Properties()
        localProps.inputStream().use { p.load(it) }
        p.getProperty("gemini_api_key")?.let { key -> environment("GEMINI_API_KEY", key) }
        p.getProperty("gemini_model")?.let { m -> environment("GEMINI_MODEL", m) }
    }
    // Let the harness find the fixtures regardless of the working directory.
    systemProperty("fieldcapture.fixtures", rootProject.file("eval/fixtures").absolutePath)
    systemProperty("fieldcapture.reportDir", rootProject.file("docs").absolutePath)
}

// ./gradlew :eval:samples -Pgemini  — regenerate the 3 sample job records in docs/sample-records/
//   by running the real production pipeline (Gemini extraction) over the seeded fixtures.
tasks.register<JavaExec>("samples") {
    group = "application"
    description = "Generate docs/sample-records/*.json from the real pipeline (needs -Pgemini)."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.fieldcapture.eval.SampleRecordsKt")
    val localProps = rootProject.file("local.properties")
    if (localProps.exists()) {
        val p = Properties()
        localProps.inputStream().use { p.load(it) }
        p.getProperty("gemini_api_key")?.let { key -> environment("GEMINI_API_KEY", key) }
        p.getProperty("gemini_model")?.let { m -> environment("GEMINI_MODEL", m) }
    }
    systemProperty("fieldcapture.fixtures", rootProject.file("eval/fixtures").absolutePath)
    systemProperty("fieldcapture.samplesDir", rootProject.file("docs/sample-records").absolutePath)
}

tasks.test {
    useJUnitPlatform()
}
