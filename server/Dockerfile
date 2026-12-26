# Not Alpine: the generator for the gRPC code needs glibc.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties settings-gradle.lockfile* buildscript-gradle.lockfile* gradle.lockfile* ./
COPY gradle gradle
COPY api api
COPY client client
COPY domain domain
COPY server server
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon --console=plain :server:bootJar \
    && java -Djarmode=tools -jar server/build/libs/server-*.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:25-jre-alpine
RUN adduser -S -u 10001 wayleave
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001
EXPOSE 8080 9090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "org.springframework.boot.loader.launch.JarLauncher"]
