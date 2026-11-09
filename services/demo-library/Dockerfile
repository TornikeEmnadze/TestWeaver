FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY services/platform/pom.xml services/platform/pom.xml
COPY services/demo-library services/demo-library
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -pl services/demo-library -am package
FROM eclipse-temurin:21.0.10_7-jre-alpine
RUN addgroup -S library && adduser -S library -G library
WORKDIR /app
COPY --from=build /build/services/demo-library/target/demo-library-0.1.0-SNAPSHOT.jar app.jar
USER library
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
