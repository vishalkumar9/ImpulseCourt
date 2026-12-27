# =============================================================================
# ImpulseCourt — Multi-Stage Single-Container Build (React SPA + Java 21 Spring Boot)
# Ready for 1-click Google Cloud Run deployment:
#   gcloud run deploy impulsecourt --source . --region asia-south1 --allow-unauthenticated
# =============================================================================

# Stage 1: Build React + Vite Virtual Smartphone UI (client/dist)
FROM node:22-alpine AS frontend-builder
WORKDIR /workspace/client

COPY client/package.json client/package-lock.json ./
RUN npm ci --no-audit --no-fund

COPY client/ ./
RUN npm run build

# Stage 2: Bundle client/dist into Spring Boot static/ and build Java 21 fat JAR
FROM maven:3.9.9-eclipse-temurin-21-alpine AS backend-builder
WORKDIR /workspace/backend

COPY backend/pom.xml ./
RUN mvn -B -q dependency:go-offline

COPY backend/src ./src
COPY --from=frontend-builder /workspace/client/dist ./src/main/resources/static

RUN mvn -B -Dmaven.test.skip=true package \
    && find target -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' ! -name '*.original' -exec cp {} /workspace/app.jar \;

# Stage 3: Slim non-root Java 21 JRE runtime for Google Cloud Run
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S appgroup && adduser -S appuser -G appgroup \
    && mkdir -p /tmp/impulsecourt-data \
    && chown -R appuser:appgroup /app /tmp/impulsecourt-data

COPY --from=backend-builder --chown=appuser:appgroup /workspace/app.jar /app/app.jar

USER appuser

ENV PORT=8080 \
    IMPULSECOURT_DB_PATH=/tmp/impulsecourt-data/impulsecourt \
    IMPULSECOURT_LIVE_MODE=true \
    H2_CONSOLE_ENABLED=false \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=25.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=25s --retries=3 \
    CMD wget -qO- "http://127.0.0.1:${PORT}/api/health" >/dev/null 2>&1 || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
