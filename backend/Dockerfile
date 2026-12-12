# Build the Spring Boot API without installing Java or Maven on the host.
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY backend/pom.xml ./pom.xml
COPY backend/src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --uid 10001 raviko
COPY --from=build /workspace/target/raviko-api-0.1.0.jar /app/raviko-api.jar
USER 10001
EXPOSE 8080
ENV PORT=8080
ENTRYPOINT ["java","-jar","/app/raviko-api.jar"]
