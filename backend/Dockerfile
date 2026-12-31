# Built from the repository root, because the backend includes the analyzer module:
#   docker build -f backend/Dockerfile .

# --- Stage 1: build the jar with Maven ---
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY analyzer/pom.xml analyzer/
COPY backend/pom.xml backend/
COPY analyzer/src analyzer/src
COPY backend/src backend/src
# Tests run in CI (they need Docker for PostgreSQL); the image build only packages.
RUN mvn -B -q -pl backend -am package -DskipTests

# --- Stage 2: small runtime image, non-root user ---
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S testpilot && adduser -S testpilot -G testpilot
WORKDIR /app
COPY --from=build /app/backend/target/testpilot-backend-*.jar app.jar
USER testpilot
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=6 \
  CMD wget -qO- http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
