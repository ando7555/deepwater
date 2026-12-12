FROM eclipse-temurin:25 AS build
WORKDIR /app

# Install Gradle 9.1.0 directly — avoids gradlew CRLF/permission issues on upload
RUN apt-get update -q && apt-get install -y -q wget unzip \
 && wget -q https://services.gradle.org/distributions/gradle-9.1.0-bin.zip -O /tmp/gradle.zip \
 && unzip -q /tmp/gradle.zip -d /opt \
 && rm /tmp/gradle.zip
ENV PATH="/opt/gradle-9.1.0/bin:$PATH"

COPY . .
RUN gradle :backend:bootJar --no-daemon -q

# Unpack the Spring Boot jar once at build time: classes load from plain jars, which starts faster.
RUN java -Djarmode=tools -jar backend/build/libs/backend-*-SNAPSHOT.jar extract --destination /app/extracted --application-filename app.jar

FROM eclipse-temurin:25
WORKDIR /app
COPY --from=build /app/extracted/ ./
ENV SERVER_ADDRESS=0.0.0.0
# JVM sized for a small container (measured in docs/operations/jvm-tuning.md):
# Serial GC uses less memory and fewer threads on 1-2 CPUs, the heap cap stops the JVM from taking
# a quarter of the host's RAM, and an out-of-memory error restarts the service instead of hanging it.
# Override on Railway by setting JAVA_OPTS.
ENV JAVA_OPTS="-XX:+UseSerialGC -Xmx384m -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
