# Built from the repository root (see docker-compose.yml), because the backend uses the
# analyzer module: docker build -f backend/Dockerfile .

# --- Stage 1: build the jar with Maven (build tools stay out of the final image) ---
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY analyzer/pom.xml analyzer/
COPY backend/pom.xml backend/
# Download dependencies first, so code changes don't re-download them. The analyzer is
# a module of this build, not a download, so it is left out here.
RUN mvn -B -q -pl backend -am dependency:go-offline -Dexclude=com.testpilot || true
COPY analyzer/src analyzer/src
COPY backend/src backend/src
# Tests run in CI with Testcontainers; the image build only packages.
RUN mvn -B -q -pl backend -am package -DskipTests

# --- Stage 2: small runtime image, runs as a non-root user ---
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S testpilot && adduser -S testpilot -G testpilot
WORKDIR /app
COPY --from=build /app/backend/target/testpilot-backend-*.jar app.jar
USER testpilot
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD wget -qO- http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
