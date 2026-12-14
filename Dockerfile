# syntax=docker/dockerfile:1

# ---- build ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline
COPY src src
RUN ./mvnw -q -B package -DskipTests && cp target/precare-backend-*.jar /app.jar

# ---- run ----
FROM eclipse-temurin:21-jre
# tesseract is used for OCR of photographed / scanned reports.
RUN apt-get update \
 && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng wget \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 precare \
 && mkdir -p /data/uploads && chown -R precare /data
USER precare
WORKDIR /app
COPY --from=build /app.jar app.jar
ENV PRECARE_STORAGE_DIR=/data/uploads \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8000
VOLUME /data
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s \
  CMD wget -qO- http://localhost:8000/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
