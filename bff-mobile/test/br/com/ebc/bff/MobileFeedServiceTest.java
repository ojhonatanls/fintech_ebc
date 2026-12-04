package br.com.ebc.bff;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
        server.verify();
    }

    @Test
    void naoConsultaCoreSemTokenBearer() {
        MobileFeedService service = new MobileFeedService(RestClient.builder(), "http://core.test");

        assertThrows(IllegalArgumentException.class, () -> service.carregarHomeFeed("Basic token"));
    }
}
