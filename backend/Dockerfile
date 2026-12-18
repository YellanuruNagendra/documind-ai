FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
ENV MAVEN_OPTS="-Xmx192m -XX:ActiveProcessorCount=2"
COPY pom.xml .
COPY src src
RUN mvn -B -DskipTests package
FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl fonts-dejavu-core tesseract-ocr tesseract-ocr-eng && rm -rf /var/lib/apt/lists/*
RUN groupadd --system documind && useradd --system --gid documind documind
WORKDIR /app
RUN mkdir -p /app/storage/uploads && chown -R documind:documind /app/storage
COPY --from=build /build/target/documind-backend-0.1.0-SNAPSHOT.jar app.jar
USER documind
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=65", "-XX:ActiveProcessorCount=2", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
