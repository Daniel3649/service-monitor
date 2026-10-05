# BUILD
FROM eclipse-temurin:23-jdk AS builder

WORKDIR /app

COPY --chmod=755 gradlew ./
COPY gradle ./gradle
COPY build.gradle.kts settings.gradle.kts ./

COPY src ./src

ARG APP_VERSION

RUN --mount=type=cache,id=service-monitor-gradle,target=/root/.gradle,sharing=locked \
    APP_VERSION="${APP_VERSION}" \
    ./gradlew bootJar --no-daemon --build-cache

# RUN
FROM eclipse-temurin:23-jre

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY --from=builder /app/build/libs/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
