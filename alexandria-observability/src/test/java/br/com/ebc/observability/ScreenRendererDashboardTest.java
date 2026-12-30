// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.observability;

import br.com.ebc.ui.sdui.ScreenRenderer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenRendererDashboardTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ScreenRenderer renderer = new ScreenRenderer();

    @Test
    void rendersMetricCardsWithEscapedContentAndThresholdStates() throws Exception {
        JsonNode dashboard = objectMapper.readTree("""
                {
                  "screenId": "ops<today>",
                  "dashboard": "EBC & Operacoes",
                  "panels": [
                    {
                      "id": "throughput",
                      "title": "TPS <hoje>",
                      "type": "metric",
                      "metric": "tps",
                      "unit": "tx/s",
                      "thresholdMode": "BELOW",
                      "warningThreshold": 20,
                      "criticalThreshold": 5
                    },
                    {
                      "id": "latency",
                      "title": "Ledger",
                      "type": "metric",
                      "metric": "latency",
                      "unit": "ms",
                      "thresholdMode": "ABOVE",
                      "warningThreshold": 50,
                      "criticalThreshold": 100
                    },
                    {
                      "id": "spi",
                      "title": "SPI",
                      "type": "metric",
                      "metric": "errors",
                      "unit": "%",
                      "thresholdMode": "ABOVE",
                      "warningThreshold": 0.05,
                      "criticalThreshold": 0.1
                    }
                  ]
                }
                """);

        String rendered = renderer.renderDashboardScreen(
                dashboard,
                Map.of(
                        "tps", new BigDecimal("25.500"),
                        "latency", new BigDecimal("75.250"),
                        "errors", new BigDecimal("0.12")));

        assertAll(
                () -> assertTrue(rendered.contains("id=\"ops&lt;today&gt;\"")),
                () -> assertTrue(rendered.contains("EBC &amp; Operacoes")),
                () -> assertTrue(rendered.contains("TPS &lt;hoje&gt;")),
                () -> assertTrue(rendered.contains("status=\"HEALTHY\"><Label>TPS")),
                () -> assertTrue(rendered.contains("status=\"WARNING\"><Label>Ledger")),
                () -> assertTrue(rendered.contains("status=\"CRITICAL\"><Label>SPI")),
                () -> assertTrue(rendered.contains("<Value>75.25</Value><Unit>ms</Unit>")));
    }

    @Test
    void rejectsDuplicatePanelIdsUnknownMetricsAndUnsupportedTypes() throws Exception {
        JsonNode dashboard = onePanelDashboard();
        JsonNode duplicate = dashboard.get("panels").get(0).deepCopy();
        ((com.fasterxml.jackson.databind.node.ArrayNode) dashboard.get("panels")).add(duplicate);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(dashboard, Map.of("tps", BigDecimal.ONE)));

        JsonNode missingMetric = onePanelDashboard();
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(missingMetric, Map.of()));

        JsonNode unsupportedType = onePanelDashboard();
        ((com.fasterxml.jackson.databind.node.ObjectNode) unsupportedType.get("panels").get(0))
                .put("type", "html");
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(
                        unsupportedType, Map.of("tps", BigDecimal.ONE)));
    }

    @Test
    void rejectsInvalidThresholdOrderMissingFieldsAndNegativeValues() throws Exception {
        JsonNode thresholds = onePanelDashboard();
        ((com.fasterxml.jackson.databind.node.ObjectNode) thresholds.get("panels").get(0))
                .put("warningThreshold", 1);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(thresholds, Map.of("tps", BigDecimal.ONE)));

        JsonNode negative = onePanelDashboard();
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(
                        negative, Map.of("tps", new BigDecimal("-0.01"))));

        JsonNode tooManyPanels = objectMapper.readTree("""
                {"screenId":"ops","dashboard":"Ops","panels":[]}
                """);
        for (int panel = 0; panel < 25; panel++) {
            ((com.fasterxml.jackson.databind.node.ArrayNode) tooManyPanels.get("panels"))
                    .add(onePanelDashboard().get("panels").get(0));
        }
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(tooManyPanels, Map.of("tps", BigDecimal.ONE)));
    }

    @Test
    void rejectsInvalidConfigurationAndOutOfRangeText() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(null, Map.of()));
        assertThrows(NullPointerException.class,
                () -> renderer.renderDashboardScreen(onePanelDashboard(), null));

        JsonNode missingId = onePanelDashboard();
        ((com.fasterxml.jackson.databind.node.ObjectNode) missingId).remove("screenId");
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(missingId, Map.of("tps", BigDecimal.ONE)));

        JsonNode longTitle = onePanelDashboard();
        ((com.fasterxml.jackson.databind.node.ObjectNode) longTitle.get("panels").get(0))
                .put("title", "x".repeat(121));
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderDashboardScreen(longTitle, Map.of("tps", BigDecimal.ONE)));
    }

    private JsonNode onePanelDashboard() throws Exception {
        return objectMapper.readTree("""
                {
                  "screenId": "ops",
                  "dashboard": "Operacoes",
                  "panels": [
                    {
                      "id": "throughput",
                      "title": "TPS",
                      "type": "metric",
                      "metric": "tps",
                      "unit": "tx/s",
                      "thresholdMode": "BELOW",
                      "warningThreshold": 20,
                      "criticalThreshold": 5
                    }
                  ]
                }
                """);
    }
}
