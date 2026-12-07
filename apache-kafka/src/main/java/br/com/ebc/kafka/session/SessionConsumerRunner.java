package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.DynamoDbSessionEventStore;
import br.com.ebc.dynamodb.session.SessionEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

public final class SessionConsumerRunner {

    private SessionConsumerRunner() {
    }

    public static void main(String[] args) {
        String bootstrapServers = requiredEnvironment("KAFKA_BOOTSTRAP_SERVERS");
        String groupId = requiredEnvironment("KAFKA_SESSION_GROUP");
        String topic = requiredEnvironment("KAFKA_SESSION_TOPIC");
        String region = requiredEnvironment("AWS_REGION");
        String tableName = environmentOrDefault(
                "DYNAMODB_SESSION_TABLE", DynamoDbSessionEventStore.DEFAULT_TABLE_NAME);

        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        try (DynamoDbClient dynamoDbClient = DynamoDbClient.builder()
                .region(Region.of(region))
                .build()) {
            SessionEventStore store = new DynamoDbSessionEventStore(dynamoDbClient, tableName);
            SessionEventProcessor processor = new SessionEventProcessor(objectMapper, store);
            try (KafkaSessionConsumer consumer = KafkaSessionConsumerFactory.create(
                    bootstrapServers, groupId, topic, processor)) {
                while (!Thread.currentThread().isInterrupted()) {
                    consumer.pollAndApply();
                }
            }
        }
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Required environment variable is missing: " + name);
        }
        return value;
    }

    private static String environmentOrDefault(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
