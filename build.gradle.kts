import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.errorprone) apply false
    alias(libs.plugins.spotless)
}

val catalog = libs

allprojects {
    group = "dev.wayleave"
    version = "0.1.0-SNAPSHOT"
}

subprojects {
    apply(plugin = "java")
    apply(plugin = "net.ltgt.errorprone")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(catalog.versions.java.get())
        }
    }

    dependencies {
        "errorprone"(catalog.errorprone.core)
        "implementation"(platform(catalog.spring.boot.bom))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testImplementation"("org.assertj:assertj-core")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    // Exact versions of the whole graph are committed, so a build is repeatable and the vulnerability scan reads them.
    dependencyLocking {
        lockAllConfigurations()
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial", "-Werror"))
        options.errorprone.disableWarningsInGeneratedCode = true
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            events("skipped", "failed")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }
}

spotless {
    java {
        target("*/src/*/java/**/*.java")
        palantirJavaFormat(catalog.versions.palantir.format.get())
        removeUnusedImports()
    }
}
