// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.ui.sdui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public class ScreenRenderer {

    private static final int MAX_TITULO_TAMANHO = 120;
    private static final int MAX_PAINES = 24;
    private static final int MAX_MOBILE_COMPONENTS = 12;
    private static final int MAX_FEED_ENTRIES = 500;
    private static final int MAX_RENDERED_ENTRIES = 50;
    private static final Pattern MOBILE_IDENTIFIER =
            Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    private static final Set<String> MOBILE_COMPONENT_TYPES = Set.of(
            "text", "balance", "account-list", "transaction-list", "pix-refund-list");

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

    public String renderMobileFeedScreen(JsonNode screenConfig, JsonNode feed) {
        if (screenConfig == null || !screenConfig.isObject()) {
            throw new IllegalArgumentException("Configuracao da tela mobile invalida");
        }
        if (feed == null || !feed.isObject()) {
            throw new IllegalArgumentException("Feed mobile invalido");
        }
        String screenId = identificadorObrigatorio(screenConfig, "screenId");
        String title = textoObrigatorio(screenConfig, "title", MAX_TITULO_TAMANHO);
        String generatedAt = textoObrigatorio(feed, "geradoEm", 40);
        validarInstante(generatedAt);
        BigDecimal totalBalance = numeroMobileObrigatorio(feed, "saldoTotal");
        JsonNode accounts = arrayMobileObrigatorio(feed, "contas");
        JsonNode transactions = arrayMobileObrigatorio(feed, "ultimasTransacoes");
        JsonNode refundNotifications = arrayMobileOptional(feed, "pixDevolucoes");
        JsonNode components = screenConfig.get("components");
        if (components == null || !components.isArray()
                || components.isEmpty() || components.size() > MAX_MOBILE_COMPONENTS) {
            throw new IllegalArgumentException("A tela deve conter de 1 a 12 componentes");
        }

        StringBuilder xml = new StringBuilder("<Screen id=\"")
                .append(escaparXml(screenId))
                .append("\"><Title>")
                .append(escaparXml(title))
                .append("</Title><GeneratedAt>")
                .append(escaparXml(generatedAt))
                .append("</GeneratedAt>");
        Set<String> componentIds = new HashSet<>();
        for (JsonNode component : components) {
            String componentId = identificadorObrigatorio(component, "id");
            if (!componentIds.add(componentId)) {
                throw new IllegalArgumentException("Identificador de componente duplicado");
            }
            String type = textoObrigatorio(component, "type", 32);
            if (!MOBILE_COMPONENT_TYPES.contains(type)) {
                throw new IllegalArgumentException("Tipo de componente mobile nao suportado");
            }
            if ("text".equals(type)) {
                xml.append(renderTextComponent(componentId, component));
            } else if ("balance".equals(type)) {
                xml.append(renderBalanceComponent(
                        componentId, component, totalBalance));
            } else if ("account-list".equals(type)) {
                xml.append(renderAccountList(componentId, component, accounts));
            } else if ("transaction-list".equals(type)) {
                xml.append(renderTransactionList(componentId, component, transactions));
            } else {
                xml.append(renderPixRefundList(
                        componentId, component, refundNotifications));
            }
        }
        return xml.append("</Screen>").toString();
    }

    private String renderTextComponent(String componentId, JsonNode component) {
        String text = textoObrigatorio(component, "text", 512);
        return "<Text id=\"" + escaparXml(componentId) + "\">"
                + escaparXml(text) + "</Text>";
    }

    private String renderBalanceComponent(
            String componentId,
            JsonNode component,
            BigDecimal balance) {
        String label = textoObrigatorio(component, "title", MAX_TITULO_TAMANHO);
        return "<Balance id=\"" + escaparXml(componentId) + "\"><Label>"
                + escaparXml(label) + "</Label><Amount currency=\"BRL\">"
                + escaparXml(formatarDecimal(balance)) + "</Amount></Balance>";
    }

    private String renderAccountList(
            String componentId,
            JsonNode component,
            JsonNode accounts) {
        String label = textoObrigatorio(component, "title", MAX_TITULO_TAMANHO);
        String emptyLabel = textoOpcional(
                component, "emptyLabel", "Nenhuma conta disponivel", MAX_TITULO_TAMANHO);
        int limit = limiteMobile(component);
        StringBuilder xml = new StringBuilder("<Accounts id=\"")
                .append(escaparXml(componentId))
                .append("\"><Label>")
                .append(escaparXml(label))
                .append("</Label>");
        Set<Long> accountIds = new HashSet<>();
        for (int index = 0; index < accounts.size(); index++) {
            JsonNode account = accounts.get(index);
            long accountId = inteiroPositivoObrigatorio(account, "contaId");
            if (!accountIds.add(accountId)) {
                throw new IllegalArgumentException("Identificador de conta duplicado no feed");
            }
            String number = textoObrigatorio(account, "numero", 32);
            String agency = textoObrigatorio(account, "agencia", 16);
            BigDecimal balance = numeroMobileObrigatorio(account, "saldo");
            String status = textoObrigatorio(account, "status", 32);
            if (index < limit) {
                xml.append("<Account id=\"")
                        .append(accountId)
                        .append("\"><Number>")
                        .append(escaparXml(number))
                        .append("</Number><Agency>")
                        .append(escaparXml(agency))
                        .append("</Agency><Balance>")
                        .append(escaparXml(formatarDecimal(balance)))
                        .append("</Balance><Status>")
                        .append(escaparXml(status))
                        .append("</Status></Account>");
            }
        }
        if (accounts.isEmpty()) {
            xml.append("<Empty>").append(escaparXml(emptyLabel)).append("</Empty>");
        }
        return xml.append("</Accounts>").toString();
    }

    private String renderTransactionList(
            String componentId,
            JsonNode component,
            JsonNode transactions) {
        String label = textoObrigatorio(component, "title", MAX_TITULO_TAMANHO);
        String emptyLabel = textoOpcional(
                component, "emptyLabel", "Nenhuma transacao disponivel", MAX_TITULO_TAMANHO);
        int limit = limiteMobile(component);
        StringBuilder xml = new StringBuilder("<Transactions id=\"")
                .append(escaparXml(componentId))
                .append("\"><Label>")
                .append(escaparXml(label))
                .append("</Label>");
        Set<Long> transactionIds = new HashSet<>();
        for (int index = 0; index < transactions.size(); index++) {
            JsonNode transaction = transactions.get(index);
            long transactionId = inteiroPositivoObrigatorio(transaction, "transacaoId");
            if (!transactionIds.add(transactionId)) {
                throw new IllegalArgumentException(
                        "Identificador de transacao duplicado no feed");
            }
            long accountId = inteiroPositivoObrigatorio(transaction, "contaId");
            BigDecimal amount = numeroMobileObrigatorio(transaction, "valor");
            String type = textoObrigatorio(transaction, "tipo", 32);
            String description = textoOpcional(transaction, "descricao", "", 256);
            String createdAt = textoObrigatorio(transaction, "criadaEm", 40);
            validarDataHoraLocal(createdAt);
            if (index < limit) {
                xml.append("<Transaction id=\"")
                        .append(transactionId)
                        .append("\" accountId=\"")
                        .append(accountId)
                        .append("\"><Amount>")
                        .append(escaparXml(formatarDecimal(amount)))
                        .append("</Amount><Type>")
                        .append(escaparXml(type))
                        .append("</Type><Description>")
                        .append(escaparXml(description))
                        .append("</Description><CreatedAt>")
                        .append(escaparXml(createdAt))
                        .append("</CreatedAt></Transaction>");
            }
        }
        if (transactions.isEmpty()) {
            xml.append("<Empty>").append(escaparXml(emptyLabel)).append("</Empty>");
        }
        return xml.append("</Transactions>").toString();
    }

    private String renderPixRefundList(
            String componentId,
            JsonNode component,
            JsonNode refunds) {
        String label = textoObrigatorio(component, "title", MAX_TITULO_TAMANHO);
        String emptyLabel = textoOpcional(
                component,
                "emptyLabel",
                "Nenhuma devolucao PIX disponivel",
                MAX_TITULO_TAMANHO);
        int limit = limiteMobile(component);
        StringBuilder xml = new StringBuilder("<PixRefunds id=\"")
                .append(escaparXml(componentId))
                .append("\"><Label>")
                .append(escaparXml(label))
                .append("</Label>");
        Set<String> refundIds = new HashSet<>();
        for (int index = 0; index < refunds.size(); index++) {
            JsonNode refund = refunds.get(index);
            String refundId = textoObrigatorio(refund, "refundId", 100);
            if (!refundIds.add(refundId)) {
                throw new IllegalArgumentException(
                        "Identificador de devolucao duplicado no feed");
            }
            inteiroPositivoObrigatorio(refund, "transacaoOriginalId");
            BigDecimal amount = numeroMobileObrigatorio(refund, "valor");
            if (amount.signum() <= 0) {
                throw new IllegalArgumentException("Valor de devolucao PIX invalido");
            }
            String status = textoObrigatorio(refund, "status", 32);
            String statusLabel = rotuloStatusDevolucaoPix(status);
            String createdAt = textoObrigatorio(refund, "criadaEm", 40);
            validarDataHoraLocal(createdAt);
            if (index < limit) {
                xml.append("<PixRefund id=\"")
                        .append(escaparXml(refundId))
                        .append("\"><Amount currency=\"BRL\">")
                        .append(escaparXml(formatarDecimal(amount)))
                        .append("</Amount><Status>")
                        .append(escaparXml(statusLabel))
                        .append("</Status><CreatedAt>")
                        .append(escaparXml(createdAt))
                        .append("</CreatedAt></PixRefund>");
            }
        }
        if (refunds.isEmpty()) {
            xml.append("<Empty>").append(escaparXml(emptyLabel)).append("</Empty>");
        }
        return xml.append("</PixRefunds>").toString();
    }

    private String rotuloStatusDevolucaoPix(String status) {
        return switch (status) {
            case "CONCLUIDA" -> "Concluida";
            case "PROCESSANDO" -> "Em processamento";
            default -> status;
        };
    }

    private JsonNode arrayMobileObrigatorio(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray() || value.size() > MAX_FEED_ENTRIES) {
            throw new IllegalArgumentException("Lista mobile invalida: " + field);
        }
        return value;
    }

    private JsonNode arrayMobileOptional(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return JsonNodeFactory.instance.arrayNode();
        }
        if (!value.isArray() || value.size() > MAX_FEED_ENTRIES) {
            throw new IllegalArgumentException("Lista mobile invalida: " + field);
        }
        return value;
    }

    private long inteiroPositivoObrigatorio(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Item do feed mobile invalido");
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber()
                || !value.canConvertToLong() || value.longValue() <= 0) {
            throw new IllegalArgumentException("Identificador mobile invalido: " + field);
        }
        return value.longValue();
    }

    private BigDecimal numeroMobileObrigatorio(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Feed mobile invalido");
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()
                || value.isFloatingPointNumber() && !Double.isFinite(value.doubleValue())) {
            throw new IllegalArgumentException("Valor monetario mobile invalido: " + field);
        }
        BigDecimal decimal = value.decimalValue();
        if (decimal.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Valor monetario mobile excede duas casas");
        }
        return decimal;
    }

    private int limiteMobile(JsonNode component) {
        JsonNode value = component.get("limit");
        if (value == null) {
            return 10;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()
                || value.intValue() < 1 || value.intValue() > MAX_RENDERED_ENTRIES) {
            throw new IllegalArgumentException("Limite de itens mobile invalido");
        }
        return value.intValue();
    }

    private String identificadorObrigatorio(JsonNode node, String field) {
        String value = textoObrigatorio(node, field, 64);
        if (!MOBILE_IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException("Identificador mobile invalido: " + field);
        }
        return value;
    }

    private String textoOpcional(
            JsonNode node,
            String field,
            String defaultValue,
            int maximumLength) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Configuracao do componente invalida");
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return defaultValue;
        }
        if (!value.isTextual() || value.asText().length() > maximumLength) {
            throw new IllegalArgumentException("Campo textual invalido: " + field);
        }
        return value.asText().trim();
    }

    private String formatarDecimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private void validarInstante(String value) {
        try {
            Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Campo geradoEm invalido", exception);
        }
    }

    private void validarDataHoraLocal(String value) {
        try {
            LocalDateTime.parse(value);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Campo criadaEm invalido", exception);
        }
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
