FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY services/platform services/platform
COPY services/demo-library/pom.xml services/demo-library/pom.xml
COPY graph graph
COPY contracts contracts
COPY fixtures/demo-context fixtures/demo-context
COPY fixtures/library-context fixtures/library-context
COPY fixtures/orders-api fixtures/orders-api
COPY runner/templates runner/templates
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -pl services/platform -am package

FROM eclipse-temurin:21.0.10_7-jre-alpine
RUN addgroup -S testweaver && adduser -S testweaver -G testweaver
WORKDIR /app
COPY --from=build /build/services/platform/target/platform-0.1.0-SNAPSHOT.jar app.jar
USER testweaver
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
