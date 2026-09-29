# BUILD
FROM eclipse-temurin:23-jdk AS builder

WORKDIR /app

COPY gradlew .
COPY gradle ./gradle
COPY build.gradle.kts .
COPY settings.gradle.kts .

RUN chmod +x gradlew

COPY src ./src

ARG APP_VERSION
ENV APP_VERSION=${APP_VERSION}

RUN --mount=type=cache,id=service-monitor-gradle,target=/root/.gradle,sharing=locked \
    ./gradlew bootJar --no-daemon --build-cache

# RUN
FROM eclipse-temurin:23-jre

WORKDIR /app

COPY --from=builder /app/build/libs/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
