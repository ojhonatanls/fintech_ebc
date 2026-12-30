// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.observability;

import br.com.ebc.ui.sdui.ScreenRenderer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransactionMetricsDashboardServiceTest {

    private static final Instant AS_OF = Instant.parse("2026-12-07T10:01:00Z");
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void turnsAlexandriaDashboardDefinitionIntoServerDrivenMetricCards() throws Exception {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofSeconds(60));
        for (int transaction = 0; transaction < 1_800; transaction++) {
            aggregator.recordTransactionCompleted(AS_OF.minusSeconds(30));
        }
        aggregator.recordLedgerLatency(new BigDecimal("35.000"), AS_OF.minusSeconds(2));
        for (int response = 0; response < 99; response++) {
            aggregator.recordSpiResponse(true, AS_OF.minusSeconds(1));
        }
        aggregator.recordSpiResponse(false, AS_OF);
        aggregator.recordSessionEventOutcome(
                TransactionMetricsAggregator.SessionEventOutcome.CONFLICT,
                AS_OF);
        aggregator.recordSessionBatchCommitFailure(AS_OF);
        TransactionMetricsDashboardService service = new TransactionMetricsDashboardService(
                aggregator, new ScreenRenderer());

        String rendered = service.render(loadDashboard(), AS_OF);

        assertAll(
                () -> assertTrue(rendered.contains("id=\"transaction-operations\"")),
                () -> assertTrue(
                        rendered.contains("status=\"HEALTHY\"><Label>TPS")),
                () -> assertTrue(
                        rendered.contains("status=\"HEALTHY\"><Label>Latência Média do Ledger")),
                () -> assertTrue(
                        rendered.contains("status=\"CRITICAL\"><Label>Taxa de Erro do SPI")),
                () -> assertTrue(rendered.contains("Conflitos de versão de sessão")),
                () -> assertTrue(rendered.contains("Falhas de confirmação de lote Kafka")));
    }

    @Test
    void rejectsDashboardWindowThatDoesNotMatchTheMetricAggregator() throws Exception {
        TransactionMetricsDashboardService service = new TransactionMetricsDashboardService(
                new TransactionMetricsAggregator(Duration.ofSeconds(60)),
                new ScreenRenderer());
        JsonNode dashboard = loadDashboard();
        ((com.fasterxml.jackson.databind.node.ObjectNode) dashboard).put("windowSeconds", 30);

        assertThrows(IllegalArgumentException.class, () -> service.render(dashboard, AS_OF));
    }

    @Test
    void loadsDashboardContractFromAlexandriaResource() throws Exception {
        JsonNode dashboard = loadDashboard();

        assertTrue(dashboard.get("panels").isArray());
        assertTrue(dashboard.get("panels").size() >= 8);
    }

    private JsonNode loadDashboard() throws Exception {
        try (InputStream dashboard = getClass().getResourceAsStream(
                "/dashboards/TransactionMetrics.json")) {
            if (dashboard == null) {
                throw new IllegalStateException("Alexandria dashboard resource is missing");
            }
            return objectMapper.readTree(dashboard);
        }
    }
}
