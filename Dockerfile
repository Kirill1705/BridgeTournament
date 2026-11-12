FROM eclipse-temurin:25-jdk AS builder
WORKDIR /workspace
COPY gradlew build.gradle settings.gradle ./
COPY gradle/wrapper/ gradle/wrapper/
RUN chmod +x gradlew
COPY src/ src/
COPY third-party/dds/dds-ffm-3.1.1.jar third-party/dds/
RUN ./gradlew --no-daemon bootJar

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=builder /workspace/build/libs/app.jar app.jar
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "app.jar"]
