# Build stage: Maven and the JDK live here, so the host needs neither.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# Resolve dependencies first so they stay cached when only the source changes.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q package -DskipTests

# Run stage: only a Java runtime and the jar.
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/webhook-delivery-service-*.jar app.jar
USER 1000
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
