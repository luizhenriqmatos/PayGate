# ---- build stage: compiles the jar (tests run in CI with `mvn verify`, not here) ----
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn -B -q -DskipTests dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests -Djacoco.skip=true package

# ---- runtime stage: JRE only, non-root user ----
FROM eclipse-temurin:21-jre
RUN groupadd --system paygate && useradd --system --gid paygate --home /app paygate
WORKDIR /app
COPY --from=build /workspace/target/paygate-1.2.0.jar /app/app.jar
USER paygate
EXPOSE 8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
