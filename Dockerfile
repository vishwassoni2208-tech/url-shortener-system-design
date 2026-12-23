FROM maven:3.9-eclipse-temurin-17-alpine AS build
WORKDIR /project
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q verify

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /project/target/linksmith.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=55","-XX:+ExitOnOutOfMemoryError","-Djava.awt.headless=true","-jar","app.jar"]
