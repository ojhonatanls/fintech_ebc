// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.DynamoDbSessionEventStore;
import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.observability.TransactionMetricsSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;
import software.amazon.awssdk.services.dynamodb.model.TableStatus;

import java.net.URI;
import java.time.Instant;
import java.util.Set;

public final class SessionConsumerRunner {

    private static final System.Logger LOG =
            System.getLogger(SessionConsumerRunner.class.getName());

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

        try (DynamoDbClient dynamoDbClient = createDynamoDbClient(region)) {
            TableStatus tableStatus = dynamoDbClient.describeTable(request ->
                    request.tableName(tableName)).table().tableStatus();
            if (tableStatus != TableStatus.ACTIVE) {
                throw new IllegalStateException("EBC_SES_TABLE_NOT_ACTIVE");
            }
            SessionEventStore store = new DynamoDbSessionEventStore(dynamoDbClient, tableName);
            SessionEventProcessor processor = new SessionEventProcessor(objectMapper, store);
            try (KafkaSessionConsumer consumer = KafkaSessionConsumerFactory.create(
                    bootstrapServers, groupId, topic, processor)) {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        KafkaSessionConsumer.BatchResult batch =
                                consumer.pollAndApplyDetailed();
                        if (batch.readCount() > 0) {
                            LOG.log(System.Logger.Level.INFO,
                                    "EBC_SES_BATCH read={0} applied={1} duplicate={2} stale={3}",
                                    batch.readCount(),
                                    batch.appliedCount(),
                                    batch.duplicateCount(),
                                    batch.staleCount());
                        }
                    } catch (RuntimeException failure) {
                        TransactionMetricsSnapshot snapshot =
                                processor.metricsSnapshot(Instant.now());
                        LOG.log(System.Logger.Level.ERROR,
                                "EBC_SES_BATCH_ABORTED conflicts={0} commitFailures={1} failure={2}",
                                snapshot.sessionEventConflictCount(),
                                snapshot.sessionBatchCommitFailureCount(),
                                sessionFailureCode(failure));
                        throw failure;
                    }
                }
            }
        }
    }

    private static DynamoDbClient createDynamoDbClient(String region) {
        DynamoDbClientBuilder builder = DynamoDbClient.builder()
                .region(Region.of(region));
        String endpoint = System.getenv("DYNAMODB_ENDPOINT_URL");
        if (endpoint != null && !endpoint.isBlank()) {
            URI uri = URI.create(endpoint);
            if (uri.getHost() == null
                    || uri.getScheme() == null
                    || !Set.of("http", "https").contains(uri.getScheme())) {
                throw new IllegalArgumentException("DYNAMODB_ENDPOINT_URL is invalid");
            }
            builder.endpointOverride(uri);
        }
        return builder.build();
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

    private static String sessionFailureCode(RuntimeException failure) {
        if (failure instanceof IllegalStateException
                && "EBC_SES_VERSION_CONFLICT".equals(failure.getMessage())) {
            return "EBC_SES_VERSION_CONFLICT";
        }
        return failure.getClass().getSimpleName();
    }
}
