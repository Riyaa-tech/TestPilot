# --- Stage 1: build the jar with Maven (build tools stay out of the final image) ---
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
# Tests run in CI with Testcontainers; the image build only packages.
RUN mvn -B -q package -DskipTests

# --- Stage 2: small runtime image, runs as a non-root user ---
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S testpilot && adduser -S testpilot -G testpilot
WORKDIR /app
COPY --from=build /app/target/testpilot-backend-*.jar app.jar
USER testpilot
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD wget -qO- http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
