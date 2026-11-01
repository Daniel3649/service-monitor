# BUILD
FROM eclipse-temurin:23-jdk AS builder

WORKDIR /workspace

COPY . .

RUN --mount=type=cache,id=service-monitor-gradle,target=/root/.gradle,sharing=locked \
    ./backend/gradlew -p prober installDist --no-daemon --build-cache

# RUN
FROM eclipse-temurin:23-jre

WORKDIR /app

COPY --from=builder --chown=10001:10001 /workspace/prober/build/install/service-monitor-business-prober/ ./

ENV JAVA_OPTS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:-UsePerfData"

USER 10001:10001

EXPOSE 9500

ENTRYPOINT ["/app/bin/service-monitor-business-prober"]
