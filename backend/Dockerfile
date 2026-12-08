# Backend SmartDrone: build bằng Maven + JDK 21, chạy trên JRE 21.
# docker compose build backend (xem docker-compose.yml ở thư mục gốc).

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# Tải thư viện trước, tách khỏi mã nguồn: sửa code không phải tải lại thư viện.
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests && cp target/*.jar /app.jar

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 smartdrone && mkdir -p /app/logs && chown smartdrone /app/logs
COPY --from=build /app.jar /app/app.jar
USER smartdrone
EXPOSE 5000
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
