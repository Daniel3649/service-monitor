FROM eclipse-temurin:23-jdk AS builder
WORKDIR /workspace
COPY backend/gradlew backend/gradlew
COPY backend/gradle/wrapper backend/gradle/wrapper
COPY backend/gradle/libs.versions.toml backend/gradle/libs.versions.toml
COPY prober/settings.gradle.kts prober/build.gradle.kts prober/
COPY prober/src prober/src
RUN --mount=type=cache,id=service-monitor-gradle,target=/root/.gradle,sharing=locked \
    ./backend/gradlew -p prober installDist --no-daemon --build-cache

FROM eclipse-temurin:23-jre
WORKDIR /app
COPY --from=builder --chown=10001:10001 /workspace/prober/build/install/service-monitor-business-prober/ ./
ENV JAVA_OPTS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:-UsePerfData"
USER 10001:10001
EXPOSE 9500
ENTRYPOINT ["/app/bin/service-monitor-business-prober"]
