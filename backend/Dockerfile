# Multi-stage Dockerfile for Spring Boot Backend
FROM maven:3.9.6-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn clean package -DskipTests

FROM eclipse-temurin:17-jre-alpine
RUN apk add --no-cache postgresql16-client
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
RUN mkdir -p /app/db-center-data
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
