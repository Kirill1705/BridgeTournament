FROM eclipse-temurin:25-jdk AS dds
WORKDIR /dds
COPY third-party/dds/dds-ffm-3.1.1.jar dds.jar
RUN jar --extract --file dds.jar native/linux-x86_64/libdds.so

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY build/libs/app-mcp.jar app.jar
COPY --from=dds /dds/native/linux-x86_64/libdds.so /app/dds/libdds.so
ENV DDS_LIBRARY_PATH=/app/dds/libdds.so
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "app.jar"]
