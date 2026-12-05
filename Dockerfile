FROM eclipse-temurin:17-jdk AS builder
WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies

COPY src ./src
RUN ./gradlew --no-daemon clean bootJar \
    && cp build/libs/*-SNAPSHOT.jar /workspace/app.jar

FROM eclipse-temurin:17-jre
RUN groupadd --system app \
    && useradd --system --gid app --home-dir /app --no-create-home app
WORKDIR /app

COPY --from=builder --chown=app:app /workspace/app.jar /app/app.jar

USER app
EXPOSE 8090 9090

# Docker always runs production; no runtime environment switching.
ENTRYPOINT ["java", "-Dspring.profiles.active=production", "-jar", "/app/app.jar"]
