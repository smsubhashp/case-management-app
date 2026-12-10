# syntax=docker/dockerfile:1.7
# ---------- build stage: Maven + Kogito code generation ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
# cache dependencies between builds
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline || true
COPY src ./src
COPY rules ./rules
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package \
 && cp target/case-management-app-*.jar /app.jar

# ---------- runtime stage ----------
FROM eclipse-temurin:21-jre
RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --home /app app \
 && mkdir -p /app/data /app/rules && chown -R app:app /app
WORKDIR /app
COPY --from=build --chown=app:app /app.jar /app/app.jar
# default rules baked into the image; mount a folder / ConfigMap over /app/rules to change them without a rebuild
COPY --chown=app:app rules/ /app/rules/
USER app
ENV PORT=8090 \
    APP_RULES_DIR=/app/rules \
    APP_USERS_CSV_PATH=/app/data/users.csv \
    APP_ARCHIVE_SIMULATED_FOLDER=/app/data/archive \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8090
VOLUME ["/app/data"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
