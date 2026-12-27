import net.ltgt.gradle.errorprone.errorprone

plugins {
    `java-library`
    alias(libs.plugins.protobuf)
}

// The gRPC API and the code generated from it. Applications in other languages take the .proto file.
dependencies {
    // Applications get the versions as well.
    api(platform(libs.spring.boot.bom))
    api("io.grpc:grpc-protobuf")
    api("io.grpc:grpc-stub")
    constraints {
        api(libs.guava) {
            because("gRPC brings 33.6.0, which has GHSA-xxph-c9ww-hj94")
        }
    }
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.get()}"
    }
    plugins {
        create("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:${libs.versions.grpc.get()}"
        }
    }
    generateProtoTasks {
        all().forEach { task ->
            task.plugins {
                create("grpc") {
                    option("@generated=omit")
                }
            }
        }
    }
}

// Nobody writes this code, so nobody can follow warnings about it.
tasks.named<JavaCompile>("compileJava") {
    options.release = 21
    options.compilerArgs.removeAll { it.startsWith("-Xlint") || it == "-Werror" }
    options.errorprone.enabled = false
}
