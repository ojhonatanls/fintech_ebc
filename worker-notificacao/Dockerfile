FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY worker-notificacao/pom.xml ./worker-notificacao/pom.xml
COPY worker-notificacao/src ./worker-notificacao/src
RUN mvn -B -f worker-notificacao/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /workspace/worker-notificacao/target/worker-notificacao-0.0.1-SNAPSHOT.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]
