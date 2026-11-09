FROM maven:3.9.11-eclipse-temurin-21
WORKDIR /warmup
COPY runner/templates/project/pom.xml ./pom.xml
COPY runner/templates/project/src/main ./src/main
RUN mkdir -p src/test/java/generated && printf '%s\n' 'package generated; public class CacheTest { @org.testng.annotations.Test public void warmup() {} }' > src/test/java/generated/CacheTest.java
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp test && cp -a /root/.m2/repository /opt/maven-repository
RUN mkdir -p /suite /work && chown 1000:1000 /work && chmod -R a+rX /opt/maven-repository
USER 1000:1000
WORKDIR /work
ENV MAVEN_OPTS="-Duser.home=/tmp"
CMD ["mvn", "-B", "-ntp", "-o", "-Dmaven.repo.local=/opt/maven-repository", "test"]
