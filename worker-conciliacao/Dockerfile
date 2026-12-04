FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY worker-conciliacao/pom.xml ./worker-conciliacao/pom.xml
COPY worker-conciliacao/src ./worker-conciliacao/src
RUN mvn -B -f worker-conciliacao/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /workspace/worker-conciliacao/target/worker-conciliacao-0.0.1-SNAPSHOT.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]
