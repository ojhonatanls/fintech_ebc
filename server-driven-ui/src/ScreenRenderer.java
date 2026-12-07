package br.com.ebc.ui.sdui;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class ScreenRenderer {

    private static final int MAX_TITULO_TAMANHO = 120;
    private static final int MAX_PAINES = 24;

    public String renderHomeScreen(JsonNode serverConfig) {
        if (serverConfig == null || !serverConfig.isObject()) {
            throw new IllegalArgumentException("Configuracao da tela inicial invalida");
        }

        JsonNode titulo = serverConfig.get("promoTitle");
        if (titulo == null || !titulo.isTextual() || titulo.asText().isBlank()) {
            throw new IllegalArgumentException("Titulo promocional obrigatorio");
        }
        if (titulo.asText().length() > MAX_TITULO_TAMANHO) {
            throw new IllegalArgumentException("Titulo promocional excede o tamanho permitido");
        }

        return "<View><Text>" + escaparXml(titulo.asText().trim()) + "</Text></View>";
    }

    public String renderDashboardScreen(
            JsonNode dashboard,
            Map<String, BigDecimal> metricValues) {
        if (dashboard == null || !dashboard.isObject()) {
            throw new IllegalArgumentException("Configuracao do painel invalida");
        }
        Objects.requireNonNull(metricValues, "Os valores das metricas sao obrigatorios");
        String screenId = textoObrigatorio(dashboard, "screenId", 64);
        String title = textoObrigatorio(dashboard, "dashboard", MAX_TITULO_TAMANHO);
        JsonNode panels = dashboard.get("panels");
        if (panels == null || !panels.isArray()
                || panels.isEmpty() || panels.size() > MAX_PAINES) {
            throw new IllegalArgumentException("A configuracao deve conter de 1 a 24 paineis");
        }

        StringBuilder xml = new StringBuilder("<Screen id=\"")
                .append(escaparXml(screenId))
                .append("\"><Title>")
                .append(escaparXml(title))
                .append("</Title>");
        Set<String> panelIds = new HashSet<>();
        for (JsonNode panel : panels) {
            String panelId = textoObrigatorio(panel, "id", 64);
            if (!panelIds.add(panelId)) {
                throw new IllegalArgumentException("Identificador de painel duplicado");
            }
            String panelTitle = textoObrigatorio(panel, "title", MAX_TITULO_TAMANHO);
            String type = textoObrigatorio(panel, "type", 32);
            if (!"metric".equals(type)) {
                throw new IllegalArgumentException("Tipo de painel nao suportado");
            }
            String metricName = textoObrigatorio(panel, "metric", 64);
            String unit = textoObrigatorio(panel, "unit", 24);
            String thresholdMode = textoObrigatorio(panel, "thresholdMode", 8);
            BigDecimal warningThreshold = numeroObrigatorio(panel, "warningThreshold");
            BigDecimal criticalThreshold = numeroObrigatorio(panel, "criticalThreshold");
            BigDecimal metricValue = metricValues.get(metricName);
            if (metricValue == null || metricValue.signum() < 0) {
                throw new IllegalArgumentException("Valor da metrica ausente ou negativo");
            }
            validarLimiares(thresholdMode, warningThreshold, criticalThreshold);

            xml.append("<Panel id=\"")
                    .append(escaparXml(panelId))
                    .append("\" type=\"metric\" status=\"")
                    .append(classificar(
                            metricValue, thresholdMode, warningThreshold, criticalThreshold))
                    .append("\"><Label>")
                    .append(escaparXml(panelTitle))
                    .append("</Label><Value>")
                    .append(escaparXml(metricValue.stripTrailingZeros().toPlainString()))
                    .append("</Value><Unit>")
                    .append(escaparXml(unit))
                    .append("</Unit></Panel>");
        }
        return xml.append("</Screen>").toString();
    }

    private String textoObrigatorio(JsonNode node, String field, int maximumLength) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Configuracao de painel invalida");
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()
                || value.asText().isBlank() || value.asText().length() > maximumLength) {
            throw new IllegalArgumentException("Campo textual invalido: " + field);
        }
        return value.asText().trim();
    }

    private BigDecimal numeroObrigatorio(JsonNode panel, String field) {
        JsonNode value = panel.get(field);
        if (value == null || !value.isNumber() || value.decimalValue().signum() < 0) {
            throw new IllegalArgumentException("Campo numerico invalido: " + field);
        }
        return value.decimalValue();
    }

    private void validarLimiares(
            String mode,
            BigDecimal warningThreshold,
            BigDecimal criticalThreshold) {
        if ("ABOVE".equals(mode)
                && warningThreshold.compareTo(criticalThreshold) <= 0) {
            return;
        }
        if ("BELOW".equals(mode)
                && warningThreshold.compareTo(criticalThreshold) >= 0) {
            return;
        }
        throw new IllegalArgumentException("Modo ou ordem dos limiares invalida");
    }

    private String classificar(
            BigDecimal value,
            String mode,
            BigDecimal warningThreshold,
            BigDecimal criticalThreshold) {
        if ("ABOVE".equals(mode)) {
            if (value.compareTo(criticalThreshold) >= 0) {
                return "CRITICAL";
            }
            if (value.compareTo(warningThreshold) >= 0) {
                return "WARNING";
            }
            return "HEALTHY";
        }
        if (value.compareTo(criticalThreshold) <= 0) {
            return "CRITICAL";
        }
        if (value.compareTo(warningThreshold) <= 0) {
            return "WARNING";
        }
        return "HEALTHY";
    }

    private String escaparXml(String texto) {
        return texto.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
