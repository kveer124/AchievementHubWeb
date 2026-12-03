FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/achievementhub-web-0.1.0.jar /app/achievementhub.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/achievementhub.jar"]
CMD ["--spring.profiles.active=render"]
