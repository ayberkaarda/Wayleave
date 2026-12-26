plugins {
    `java-library`
}

// For applications that ask Wayleave. It knows the HTTP API and nothing of the service, so it does not use the domain.
dependencies {
    implementation("tools.jackson.core:jackson-databind")
    api("org.jspecify:jspecify")
    // Only for applications that have them anyway.
    compileOnly(platform(libs.spring.boot.bom))
    compileOnly("org.springframework.security:spring-security-core")
    compileOnly("org.springframework.security:spring-security-web")
    compileOnly("jakarta.servlet:jakarta.servlet-api")

    testImplementation("org.springframework.security:spring-security-core")
    testImplementation("org.springframework.security:spring-security-web")
    testImplementation("jakarta.servlet:jakarta.servlet-api")
}

// Applications can be on the previous long-term release.
tasks.named<JavaCompile>("compileJava") {
    options.release = 21
}
