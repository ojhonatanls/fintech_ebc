FROM maven:3.9.9-eclipse-temurin-17 AS build

WORKDIR /workspace
COPY apache-kafka/pom.xml ./apache-kafka/pom.xml
COPY apache-kafka/src ./apache-kafka/src
COPY dynamodb/src/main/java ./dynamodb/src/main/java
COPY alexandria-observability/src/main/java ./alexandria-observability/src/main/java
COPY server-driven-ui/src ./server-driven-ui/src
RUN mvn -f apache-kafka/pom.xml -DskipTests package dependency:copy-dependencies

FROM eclipse-temurin:17-jre

WORKDIR /app
COPY --from=build /workspace/apache-kafka/target/classes /app/classes
COPY --from=build /workspace/apache-kafka/target/dependency /app/dependency
ENTRYPOINT ["java", "-cp", "/app/classes:/app/dependency/*", "br.com.ebc.kafka.session.SessionConsumerRunner"]
