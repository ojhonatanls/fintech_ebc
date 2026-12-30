// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.ui.sdui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenRendererMobileFeedTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ScreenRenderer renderer = new ScreenRenderer();

    @Test
    void rendersTheBffHomeFeedWithEscapedContentAndNegativeBalance() throws Exception {
        JsonNode config = mobileHomeConfig();
        JsonNode feed = objectMapper.readTree("""
                {
                  "geradoEm": "2026-12-07T11:23:00Z",
                  "saldoTotal": -15.50,
                  "contas": [
                    {
                      "contaId": 101,
                      "numero": "<12345>",
                      "agencia": "0001",
                      "saldo": -15.50,
                      "status": "ATIVA & OK"
                    }
                  ],
                  "ultimasTransacoes": [
                    {
                      "transacaoId": 9001,
                      "contaId": 101,
                      "valor": 15.50,
                      "tipo": "PIX",
                      "descricao": "PIX <teste> & retorno",
                      "criadaEm": "2026-12-07T10:30:45"
                    }
                  ]
                }
                """);

        String rendered = renderer.renderMobileFeedScreen(config, feed);

        assertTrue(rendered.contains("id=\"mobile-home-v2\""));
        assertTrue(rendered.contains("<Amount currency=\"BRL\">-15.5</Amount>"));
        assertTrue(rendered.contains("<Number>&lt;12345&gt;</Number>"));
        assertTrue(rendered.contains("<Status>ATIVA &amp; OK</Status>"));
        assertTrue(rendered.contains("PIX &lt;teste&gt; &amp; retorno"));
        assertTrue(rendered.contains("<CreatedAt>2026-12-07T10:30:45</CreatedAt>"));
        assertFalse(rendered.contains("<12345>"));
    }

    @Test
    void rendersStaticTextAndEmptyFeedLists() throws Exception {
        JsonNode config = objectMapper.readTree("""
                {
                  "screenId": "welcome",
                  "title": "Inicio",
                  "components": [
                    {"id": "welcome-copy", "type": "text", "text": "Conta digital"},
                    {"id": "accounts", "type": "account-list", "title": "Contas"},
                    {"id": "transactions", "type": "transaction-list", "title": "Transacoes"},
                    {"id": "pix-refunds", "type": "pix-refund-list", "title": "Devolucoes"}
                  ]
                }
                """);
        JsonNode feed = emptyFeed();

        String rendered = renderer.renderMobileFeedScreen(config, feed);

        assertTrue(rendered.contains("<Text id=\"welcome-copy\">Conta digital</Text>"));
        assertTrue(rendered.contains("<Empty>Nenhuma conta disponivel</Empty>"));
        assertTrue(rendered.contains("<Empty>Nenhuma transacao disponivel</Empty>"));
        assertTrue(rendered.contains("<Empty>Nenhuma devolucao PIX disponivel</Empty>"));
    }

    @Test
    void rendersRefundStateAndCentBoundaryFromTheMobileFeed() throws Exception {
        JsonNode feed = objectMapper.readTree("""
                {
                  "geradoEm":"2026-12-26T11:23:00Z",
                  "saldoTotal":0.00,
                  "contas":[],
                  "ultimasTransacoes":[],
                  "pixDevolucoes":[
                    {"refundId":"MED<&>31","transacaoOriginalId":101,
                     "transacaoDevolucaoId":102,"valor":0.01,"status":"PROCESSANDO",
                     "motivo":"FRAUD","criadaEm":"2026-12-26T10:20:00",
                     "campoLegado":null}
                  ]
                }
                """);

        String rendered = renderer.renderMobileFeedScreen(mobileHomeConfig(), feed);

        assertTrue(rendered.contains("<PixRefunds id=\"pix-refunds\">"));
        assertTrue(rendered.contains("id=\"MED&lt;&amp;&gt;31\""));
        assertTrue(rendered.contains("<Amount currency=\"BRL\">0.01</Amount>"));
        assertTrue(rendered.contains("<Status>Em processamento</Status>"));
    }

    @Test
    void rendersLegacyRefundWithoutReasonAndKeepsUnknownFieldsOutOfTheScreen()
            throws Exception {
        JsonNode feed = objectMapper.readTree("""
                {
                  "geradoEm":"2026-12-26T11:23:00Z",
                  "saldoTotal":0.00,
                  "contas":[],
                  "ultimasTransacoes":[],
                  "pixDevolucoes":[
                    {"refundId":"MED-LEGADO","transacaoOriginalId":101,
                     "valor":0.01,"status":"PROCESSANDO","motivo":"FRAUD",
                     "criadaEm":"2026-12-26T10:20:00","campoAdicional":"privado"}
                  ]
                }
                """);

        String rendered = renderer.renderMobileFeedScreen(mobileHomeConfig(), feed);

        assertTrue(rendered.contains("<Status>Em processamento</Status>"));
        assertFalse(rendered.contains("campoAdicional"));
        assertFalse(rendered.contains("FRAUD"));
    }

    @Test
    void rejectsDuplicateRefundIdsInvalidMoneyAndMalformedRefundTimes() throws Exception {
        ObjectNode duplicate = (ObjectNode) emptyFeed();
        ArrayNode refunds = objectMapper.createArrayNode();
        refunds.add(objectMapper.readTree("""
                {"refundId":"MED-1","transacaoOriginalId":101,"valor":0.01,
                 "status":"CONCLUIDA","criadaEm":"2026-12-26T10:20:00"}
                """));
        refunds.add(objectMapper.readTree("""
                {"refundId":"MED-1","transacaoOriginalId":101,"valor":0.01,
                 "status":"CONCLUIDA","criadaEm":"2026-12-26T10:20:00"}
                """));
        duplicate.set("pixDevolucoes", refunds);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(mobileHomeConfig(), duplicate));

        ObjectNode negative = (ObjectNode) emptyFeed();
        negative.set("pixDevolucoes", objectMapper.createArrayNode().add(
                objectMapper.readTree("""
                        {"refundId":"MED-2","transacaoOriginalId":101,"valor":-0.01,
                         "status":"CONCLUIDA","criadaEm":"2026-12-26T10:20:00"}
                        """)));
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(mobileHomeConfig(), negative));

        ObjectNode malformedDate = (ObjectNode) emptyFeed();
        malformedDate.set("pixDevolucoes", objectMapper.createArrayNode().add(
                objectMapper.readTree("""
                        {"refundId":"MED-3","transacaoOriginalId":101,"valor":0.01,
                         "status":"CONCLUIDA","criadaEm":"ontem"}
                        """)));
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(mobileHomeConfig(), malformedDate));
    }

    @Test
    void rejectsInvalidComponentsIdsAndAmounts() throws Exception {
        JsonNode feed = emptyFeed();
        JsonNode duplicateIds = objectMapper.readTree("""
                {
                  "screenId": "home",
                  "title": "Home",
                  "components": [
                    {"id": "balance", "type": "balance", "title": "Saldo"},
                    {"id": "balance", "type": "text", "text": "Outro"}
                  ]
                }
                """);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(duplicateIds, feed));

        JsonNode unknownType = objectMapper.readTree("""
                {
                  "screenId": "home",
                  "title": "Home",
                  "components": [{"id": "web", "type": "html"}]
                }
                """);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(unknownType, feed));

        ObjectNode invalidBalance = (ObjectNode) feed;
        invalidBalance.put("saldoTotal", "12.00");
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(mobileHomeConfig(), invalidBalance));

        invalidBalance.put("saldoTotal", 12.345);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(mobileHomeConfig(), invalidBalance));
    }

    @Test
    void rejectsDuplicateFeedIdsMalformedDatesAndOversizedLists() throws Exception {
        JsonNode config = mobileHomeConfig();
        ObjectNode duplicateAccounts = (ObjectNode) objectMapper.readTree("""
                {
                  "geradoEm": "2026-12-07T11:23:00Z",
                  "saldoTotal": 20.00,
                  "contas": [
                    {"contaId": 101, "numero": "1", "agencia": "1", "saldo": 10.00, "status": "ATIVA"},
                    {"contaId": 101, "numero": "2", "agencia": "1", "saldo": 10.00, "status": "ATIVA"}
                  ],
                  "ultimasTransacoes": []
                }
                """);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(config, duplicateAccounts));

        ObjectNode duplicateTransactions = (ObjectNode) objectMapper.readTree("""
                {
                  "geradoEm": "2026-12-07T11:23:00Z",
                  "saldoTotal": 20.00,
                  "contas": [],
                  "ultimasTransacoes": [
                    {"transacaoId": 501, "contaId": 101, "valor": 10.00, "tipo": "PIX",
                     "descricao": "A", "criadaEm": "2026-12-07T10:30:45"},
                    {"transacaoId": 501, "contaId": 101, "valor": 10.00, "tipo": "PIX",
                     "descricao": "B", "criadaEm": "2026-12-07T10:30:45"}
                  ]
                }
                """);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(config, duplicateTransactions));

        JsonNode malformedDate = objectMapper.readTree("""
                {
                  "geradoEm": "ontem",
                  "saldoTotal": 0.00,
                  "contas": [],
                  "ultimasTransacoes": []
                }
                """);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(config, malformedDate));

        ObjectNode malformedLocalDate = (ObjectNode) objectMapper.readTree("""
                {
                  "geradoEm": "2026-12-07T11:23:00Z",
                  "saldoTotal": 10.00,
                  "contas": [],
                  "ultimasTransacoes": [
                    {"transacaoId": 501, "contaId": 101, "valor": 10.00, "tipo": "PIX",
                     "descricao": "A", "criadaEm": "ontem"}
                  ]
                }
                """);
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(config, malformedLocalDate));

        ObjectNode oversized = (ObjectNode) emptyFeed();
        ArrayNode accounts = (ArrayNode) oversized.get("contas");
        for (int index = 1; index <= 501; index++) {
            accounts.addObject()
                    .put("contaId", index)
                    .put("numero", "1")
                    .put("agencia", "1")
                    .put("saldo", BigDecimal.ZERO)
                    .put("status", "ATIVA");
        }
        assertThrows(IllegalArgumentException.class,
                () -> renderer.renderMobileFeedScreen(config, oversized));
    }

    @Test
    void limitsRenderedEntriesWhileValidatingFullFeedVolume() throws Exception {
        ObjectNode config = (ObjectNode) mobileHomeConfig();
        ((ObjectNode) config.get("components").get(1)).put("limit", 50);
        ((ObjectNode) config.get("components").get(2)).put("limit", 50);
        ObjectNode feed = (ObjectNode) emptyFeed();
        ArrayNode accounts = (ArrayNode) feed.get("contas");
        ArrayNode transactions = (ArrayNode) feed.get("ultimasTransacoes");
        for (int index = 1; index <= 500; index++) {
            accounts.addObject()
                    .put("contaId", index)
                    .put("numero", "123")
                    .put("agencia", "0001")
                    .put("saldo", new BigDecimal("10.00"))
                    .put("status", "ATIVA");
            transactions.addObject()
                    .put("transacaoId", index)
                    .put("contaId", index)
                    .put("valor", new BigDecimal("2.50"))
                    .put("tipo", "PIX")
                    .put("descricao", "Liquidacao")
                    .put("criadaEm", "2026-12-07T10:30:45");
        }

        String rendered = renderer.renderMobileFeedScreen(config, feed);

        assertEquals(50, occurrences(rendered, "<Account id="));
        assertEquals(50, occurrences(rendered, "<Transaction id="));
        assertTrue(rendered.endsWith("</Screen>"));
    }

    private JsonNode mobileHomeConfig() throws Exception {
        try (InputStream resource = getClass().getResourceAsStream("/mobile-home.json")) {
            if (resource == null) {
                throw new IllegalStateException("mobile-home.json resource is missing");
            }
            return objectMapper.readTree(resource);
        }
    }

    private JsonNode emptyFeed() throws Exception {
        return objectMapper.readTree("""
                {
                  "geradoEm": "2026-12-07T11:23:00Z",
                  "saldoTotal": 0.00,
                  "contas": [],
                  "ultimasTransacoes": []
                }
                """);
    }

    private int occurrences(String value, String token) {
        int count = 0;
        int offset = 0;
        while ((offset = value.indexOf(token, offset)) >= 0) {
            count++;
            offset += token.length();
        }
        return count;
    }
}
