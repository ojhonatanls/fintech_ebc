// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.bff;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.GET;

class MobileFeedServiceTest {

    @Test
    void agregaContasEExtratosDoTitularAutenticado() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andExpect(method(GET))
                .andExpect(header("Authorization", "Bearer token-teste"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":120.5,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andExpect(method(GET))
                .andExpect(header("Authorization", "Bearer token-teste"))
                .andRespond(withSuccess("""
                        [
                          {"id":91,"valor":25.25,"tipo":"PIX","descricao":"Pix recebido","criadoEm":"2026-12-03T12:15:00"},
                          {"id":92,"valor":12.00,"tipo":"TED","descricao":"Transferencia","criadoEm":"2026-12-03T12:30:00"}
                        ]
                        """, MediaType.APPLICATION_JSON));

        MobileFeedResponse response = new MobileFeedService(builder, "http://core.test")
                .carregarHomeFeed("Bearer token-teste");

        assertEquals(1, response.contas().size());
        assertEquals(0, response.saldoTotal().compareTo(new java.math.BigDecimal("120.50")));
        assertEquals(2, response.ultimasTransacoes().size());
        assertEquals(92L, response.ultimasTransacoes().get(0).transacaoId());
        assertEquals(0, response.pixDevolucoes().size());
        server.verify();
    }

    @Test
    void agregaSomenteDevolucoesPixRecebidasEEncaminhaAutorizacao() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andExpect(header("Authorization", "Bearer session-31"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":80.00,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andRespond(withSuccess("""
                        [
                          {"id":101,"contaOrigemId":9,"contaDestinoId":41,"valor":10.00,
                           "tipo":"PIX","status":"CONCLUIDA","nossoNumero":"E2E-RECEBIDO",
                           "criadoEm":"2026-12-26T10:00:00"},
                          {"id":102,"contaOrigemId":41,"contaDestinoId":9,"valor":5.00,
                           "tipo":"PIX","status":"CONCLUIDA","nossoNumero":"E2E-ENVIADO",
                           "criadoEm":"2026-12-26T10:01:00"}
                        ]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=0&tamanhoPagina=10"))
                .andExpect(method(GET))
                .andExpect(header("Authorization", "Bearer session-31"))
                .andExpect(queryParam("pagina", "0"))
                .andExpect(queryParam("tamanhoPagina", "10"))
                .andRespond(withSuccess("""
                        {
                          "originalEndToEndId":"E2E-RECEBIDO",
                          "transacaoOriginalId":101,
                          "valorOriginal":10.00,
                          "valorDevolvido":0.01,
                          "saldoDevolvivel":9.99,
                          "excedeValorOriginal":false,
                          "totalSolicitacoes":1,
                          "pagina":0,
                          "tamanhoPagina":10,
                          "devolucoes":[
                            {"refundId":"MED-101","valor":0.01,"motivo":"FRAUD",
                             "status":"CONCLUIDA","criadaEm":"2026-12-26T10:02:00",
                             "transacaoDevolucaoId":103,"lancamentosConciliados":true,
                             "campoLegado":null}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        MobileFeedResponse response = new MobileFeedService(builder, "http://core.test")
                .carregarHomeFeed("Bearer session-31");

        assertEquals(2, response.ultimasTransacoes().size());
        assertEquals(1, response.pixDevolucoes().size());
        assertEquals("MED-101", response.pixDevolucoes().get(0).refundId());
        assertEquals(101L, response.pixDevolucoes().get(0).transacaoOriginalId());
        assertEquals(103L, response.pixDevolucoes().get(0).transacaoDevolucaoId());
        assertEquals(0, response.pixDevolucoes().get(0).valor()
                .compareTo(new java.math.BigDecimal("0.01")));
        assertEquals("CONCLUIDA", response.pixDevolucoes().get(0).status());
        server.verify();
    }

    @Test
    void buscaSegundaPaginaDeduplicaReentregaEOrdenaPorData() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":80.00,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andRespond(withSuccess("""
                        [{"id":101,"contaDestinoId":41,"valor":10.00,"tipo":"PIX",
                          "status":"CONCLUIDA","nossoNumero":"E2E-RECEBIDO",
                          "criadoEm":"2026-12-26T10:00:00"}]
                        """, MediaType.APPLICATION_JSON));
        StringBuilder primeiraPagina = new StringBuilder("""
                {"transacaoOriginalId":101,"valorOriginal":10.00,
                 "valorDevolvido":0.11,"saldoDevolvivel":9.89,
                 "excedeValorOriginal":false,"totalSolicitacoes":11,"pagina":0,
                 "tamanhoPagina":10,"devolucoes":[
                """);
        for (int index = 0; index < 10; index++) {
            if (index > 0) {
                primeiraPagina.append(',');
            }
            primeiraPagina.append("""
                    {"refundId":"MED-%d","valor":0.01,"motivo":"FRAUD",
                     "transacaoDevolucaoId":%d,
                     "status":"CONCLUIDA","criadaEm":"2026-12-26T10:%02d:00"}
                    """.formatted(index, 2_000 + index, index));
        }
        primeiraPagina.append("]}");
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=0&tamanhoPagina=10"))
                .andRespond(withSuccess(primeiraPagina.toString(), MediaType.APPLICATION_JSON));
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=1&tamanhoPagina=10"))
                .andRespond(withSuccess("""
                        {
                          "transacaoOriginalId":101,
                          "valorOriginal":10.00,
                          "valorDevolvido":0.11,
                          "saldoDevolvivel":9.89,
                          "excedeValorOriginal":false,
                          "totalSolicitacoes":11,
                          "pagina":1,
                          "tamanhoPagina":10,
                          "devolucoes":[
                            {"refundId":"MED-0","valor":0.01,"motivo":"FRAUD",
                             "transacaoDevolucaoId":2000,
                             "status":"CONCLUIDA","criadaEm":"2026-12-26T10:00:00"},
                            {"refundId":"MED-10","valor":0.01,"motivo":"FRAUD",
                             "transacaoDevolucaoId":2010,
                             "status":"CONCLUIDA","criadaEm":"2026-12-26T10:10:00"}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        MobileFeedResponse response = new MobileFeedService(builder, "http://core.test")
                .carregarHomeFeed("Bearer session-31");

        assertEquals(11, response.pixDevolucoes().size());
        assertEquals("MED-10", response.pixDevolucoes().get(0).refundId());
        assertEquals(1L, response.pixDevolucoes().stream()
                .filter(item -> item.refundId().equals("MED-0"))
                .count());
        assertEquals(0, response.pixDevolucoes().stream()
                .map(MobileFeedResponse.PixDevolucaoResumo::valor)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)
                .compareTo(new java.math.BigDecimal("0.11")));
        server.verify();
    }

    @Test
    void rejeitaHistoricoCujoResumoNaoConservaValorOriginal() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":80.00,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andRespond(withSuccess("""
                        [{"id":101,"contaDestinoId":41,"valor":10.00,"tipo":"PIX",
                          "status":"CONCLUIDA","nossoNumero":"E2E-RECEBIDO",
                          "criadoEm":"2026-12-26T10:00:00"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=0&tamanhoPagina=10"))
                .andRespond(withSuccess("""
                        {"transacaoOriginalId":101,"valorOriginal":10.00,
                         "valorDevolvido":0.01,"saldoDevolvivel":10.00,
                         "devolucoes":[]}
                        """, MediaType.APPLICATION_JSON));

        MobileFeedService service = new MobileFeedService(builder, "http://core.test");

        assertThrows(
                IllegalStateException.class,
                () -> service.carregarHomeFeed("Bearer session-31"));
        server.verify();
    }

    @Test
    void naoApresentaDevolucaoConcluidaSemLancamentoPersistido() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":80.00,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andRespond(withSuccess("""
                        [{"id":101,"contaDestinoId":41,"valor":10.00,"tipo":"PIX",
                          "status":"CONCLUIDA","nossoNumero":"E2E-RECEBIDO",
                          "criadoEm":"2026-12-26T10:00:00"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=0&tamanhoPagina=10"))
                .andRespond(withSuccess("""
                        {"transacaoOriginalId":101,"totalSolicitacoes":1,"pagina":0,
                         "tamanhoPagina":10,"devolucoes":[
                           {"refundId":"MED-SEM-LANCAMENTO","valor":0.01,
                            "status":"CONCLUIDA","criadaEm":"2026-12-26T10:02:00"}
                         ]}
                        """, MediaType.APPLICATION_JSON));

        MobileFeedService service = new MobileFeedService(builder, "http://core.test");

        assertThrows(
                IllegalStateException.class,
                () -> service.carregarHomeFeed("Bearer session-31"));
        server.verify();
    }

    @Test
    void rejeitaPaginaQueNaoRespeitaOTamanhoSolicitado() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":80.00,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andRespond(withSuccess("""
                        [{"id":101,"contaDestinoId":41,"valor":10.00,"tipo":"PIX",
                          "status":"CONCLUIDA","nossoNumero":"E2E-RECEBIDO",
                          "criadoEm":"2026-12-26T10:00:00"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=0&tamanhoPagina=10"))
                .andRespond(withSuccess("""
                        {"transacaoOriginalId":101,"totalSolicitacoes":11,"pagina":0,
                         "tamanhoPagina":5,"devolucoes":[]}
                        """, MediaType.APPLICATION_JSON));

        MobileFeedService service = new MobileFeedService(builder, "http://core.test");

        assertThrows(
                IllegalStateException.class,
                () -> service.carregarHomeFeed("Bearer session-31"));
        server.verify();
    }

    @Test
    void aceitaResumoNuloDeContratoAntigoComCamposExtras() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":80.00,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andRespond(withSuccess("""
                        [{"id":101,"contaDestinoId":41,"valor":10.00,"tipo":"PIX",
                          "status":"CONCLUIDA","nossoNumero":"E2E-RECEBIDO",
                          "criadoEm":"2026-12-26T10:00:00"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=0&tamanhoPagina=10"))
                .andRespond(withSuccess("""
                        {
                          "transacaoOriginalId":101,
                          "valorOriginal":null,
                          "valorDevolvido":null,
                          "saldoDevolvivel":null,
                          "excedeValorOriginal":null,
                          "totalSolicitacoes":1,
                          "pagina":0,
                          "tamanhoPagina":10,
                          "campoLegado":"compat",
                          "devolucoes":[
                            {"refundId":"MED-LEGADO","valor":0.01,"motivo":null,
                             "status":"PROCESSANDO","criadaEm":"2026-12-26T10:02:00",
                             "campoAdicional":null}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        MobileFeedResponse response = new MobileFeedService(builder, "http://core.test")
                .carregarHomeFeed("Bearer session-31");

        assertEquals(1, response.pixDevolucoes().size());
        assertEquals(0, response.pixDevolucoes().get(0).valor()
                .compareTo(new java.math.BigDecimal("0.01")));
        server.verify();
    }

    @Test
    void rejeitaHistoricoDeDevolucaoComValorSemCentavosValidos() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://core.test/contas/minhas"))
                .andRespond(withSuccess("""
                        [{"id":41,"agencia":"0001","numero":"12345","saldo":80.00,"status":"ATIVA"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://core.test/extrato/12345"))
                .andRespond(withSuccess("""
                        [{"id":101,"contaDestinoId":41,"valor":10.00,"tipo":"PIX",
                          "status":"CONCLUIDA","nossoNumero":"E2E-RECEBIDO",
                          "criadoEm":"2026-12-26T10:00:00"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(
                        "http://core.test/pix/devolucoes/E2E-RECEBIDO?pagina=0&tamanhoPagina=10"))
                .andRespond(withSuccess("""
                        {"transacaoOriginalId":101,
                         "devolucoes":[
                           {"refundId":"MED-102","valor":0.001,"status":"CONCLUIDA",
                            "criadaEm":"2026-12-26T10:02:00"}
                         ]}
                        """, MediaType.APPLICATION_JSON));

        MobileFeedService service = new MobileFeedService(builder, "http://core.test");

        assertThrows(
                IllegalStateException.class,
                () -> service.carregarHomeFeed("Bearer session-31"));
        server.verify();
    }

    @Test
    void naoConsultaCoreSemTokenBearer() {
        MobileFeedService service = new MobileFeedService(RestClient.builder(), "http://core.test");

        assertThrows(IllegalArgumentException.class, () -> service.carregarHomeFeed("Basic token"));
    }
}
