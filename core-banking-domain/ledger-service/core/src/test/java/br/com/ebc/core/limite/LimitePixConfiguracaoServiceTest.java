package br.com.ebc.core.limite;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LimitePixConfiguracaoServiceTest {

    private static final LocalDateTime AGORA =
            LocalDateTime.of(2026, 12, 12, 2, 30);

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private LimitePixConfiguracaoRepository configuracaoRepository;

    @InjectMocks
    private LimitePixConfiguracaoService service;

    @BeforeEach
    void prepararRelogio() {
        service.setClock(Clock.fixed(
                Instant.parse("2026-12-12T05:30:00Z"),
                ZoneId.of("America/Sao_Paulo")));
        lenient().when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com"))
                .thenReturn(List.of(cliente()));
        lenient().when(contaRepository.findById(41L)).thenReturn(Optional.of(conta()));
        lenient().when(contaRepository.findByIdForUpdate(41L))
                .thenReturn(Optional.of(conta()));
    }

    @Test
    void consultaLimitesPadraoSemCriarConfiguracaoPersistida() {
        when(configuracaoRepository.findById(41L)).thenReturn(Optional.empty());

        LimitePixResponse resposta = service.consultar("cliente@ebc.com", 41L);

        assertAll(
                () -> assertEquals(new BigDecimal("20000.00"), resposta.limiteDiario()),
                () -> assertEquals(new BigDecimal("1000.00"), resposta.limiteNoturno()),
                () -> assertNull(resposta.limiteDiarioPendente()),
                () -> assertNull(resposta.limiteNoturnoPendente()));
        verify(configuracaoRepository, never()).save(any());
    }

    @Test
    void aplicaReducoesImediatamenteEAgendaAumentosParaVinteEQuatroHoras() {
        when(configuracaoRepository.findById(41L))
                .thenReturn(Optional.of(configuracao("12000.00", "800.00")));
        when(configuracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        LimitePixResponse resposta = service.solicitar(
                "cliente@ebc.com",
                41L,
                new LimitePixRequest(
                        new BigDecimal("10000.00"),
                        new BigDecimal("1000.00")));

        assertAll(
                () -> assertEquals(new BigDecimal("10000.00"), resposta.limiteDiario()),
                () -> assertNull(resposta.limiteDiarioPendente()),
                () -> assertEquals(new BigDecimal("800.00"), resposta.limiteNoturno()),
                () -> assertEquals(new BigDecimal("1000.00"), resposta.limiteNoturnoPendente()),
                () -> assertEquals(AGORA.plusHours(24), resposta.limiteNoturnoEfetivoEm()));
        verify(configuracaoRepository).save(any(LimitePixConfiguracao.class));
    }

    @Test
    void mantemLimiteAtualAteADataDeEfetivacaoDoAumento() {
        LimitePixConfiguracao configuracao = configuracao("15000.00", "800.00");
        configuracao.setLimiteDiarioPendente(new BigDecimal("19000.00"));
        configuracao.setLimiteDiarioEfetivoEm(AGORA.plusHours(24));
        configuracao.setLimiteNoturnoPendente(new BigDecimal("1000.00"));
        configuracao.setLimiteNoturnoEfetivoEm(AGORA.plusHours(24));
        when(configuracaoRepository.findById(41L)).thenReturn(Optional.of(configuracao));

        LimitePixConfiguracaoService.LimitesAtivos ativos =
                service.obterLimitesAtivos(41L, AGORA.plusHours(23));

        assertEquals(new BigDecimal("15000.00"), ativos.diario());
        assertEquals(new BigDecimal("800.00"), ativos.noturno());
        verify(configuracaoRepository, never()).save(any());
    }

    @Test
    void ativaAumentoNoPrazoExatoEGravaNovoLimiteParaAsProximasOperacoes() {
        LimitePixConfiguracao configuracao = configuracao("20000.00", "800.00");
        configuracao.setLimiteNoturnoPendente(new BigDecimal("1000.00"));
        configuracao.setLimiteNoturnoEfetivoEm(AGORA);
        when(configuracaoRepository.findById(41L)).thenReturn(Optional.of(configuracao));
        when(configuracaoRepository.save(configuracao)).thenReturn(configuracao);

        LimitePixConfiguracaoService.LimitesAtivos ativos =
                service.obterLimitesAtivos(41L, AGORA);

        assertEquals(new BigDecimal("1000.00"), ativos.noturno());
        assertNull(configuracao.getLimiteNoturnoPendente());
        assertNull(configuracao.getLimiteNoturnoEfetivoEm());
        verify(configuracaoRepository).save(configuracao);
    }

    @Test
    void repetirOMesmoAumentoNaoReiniciaOPrazoDeEspera() {
        LimitePixConfiguracao configuracao = configuracao("20000.00", "800.00");
        LocalDateTime prazoOriginal = AGORA.plusHours(20);
        configuracao.setLimiteNoturnoPendente(new BigDecimal("1000.00"));
        configuracao.setLimiteNoturnoEfetivoEm(prazoOriginal);
        when(configuracaoRepository.findById(41L)).thenReturn(Optional.of(configuracao));
        when(configuracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        LimitePixResponse resposta = service.solicitar(
                "cliente@ebc.com",
                41L,
                new LimitePixRequest(
                        new BigDecimal("20000.00"),
                        new BigDecimal("1000.00")));

        assertEquals(prazoOriginal, resposta.limiteNoturnoEfetivoEm());
    }

    @Test
    void reducaoDeLimiteCancelaAumentoPendente() {
        LimitePixConfiguracao configuracao = configuracao("20000.00", "500.00");
        configuracao.setLimiteNoturnoPendente(new BigDecimal("900.00"));
        configuracao.setLimiteNoturnoEfetivoEm(AGORA.plusHours(12));
        when(configuracaoRepository.findById(41L)).thenReturn(Optional.of(configuracao));
        when(configuracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        LimitePixResponse resposta = service.solicitar(
                "cliente@ebc.com",
                41L,
                new LimitePixRequest(
                        new BigDecimal("20000.00"),
                        new BigDecimal("400.00")));

        assertEquals(new BigDecimal("400.00"), resposta.limiteNoturno());
        assertNull(resposta.limiteNoturnoPendente());
        assertNull(resposta.limiteNoturnoEfetivoEm());
    }

    @Test
    void rejeitaContaDeOutroTitularSemLerOuGravarConfiguracao() {
        Conta conta = conta();
        conta.setClienteId(99L);
        when(contaRepository.findById(41L)).thenReturn(Optional.of(conta));

        assertThrows(BusinessException.class,
                () -> service.consultar("cliente@ebc.com", 41L));

        verify(configuracaoRepository, never()).findById(41L);
        verify(configuracaoRepository, never()).save(any());
    }

    @Test
    void rejeitaLimiteAcimaDoPadraoEValorComMaisDeDuasCasas() {
        assertAll(
                () -> assertThrows(BusinessException.class, () -> service.solicitar(
                        "cliente@ebc.com",
                        41L,
                        new LimitePixRequest(
                                new BigDecimal("20000.01"),
                                new BigDecimal("1000.00")))),
                () -> assertThrows(BusinessException.class, () -> service.solicitar(
                        "cliente@ebc.com",
                        41L,
                        new LimitePixRequest(
                                new BigDecimal("15000.001"),
                                new BigDecimal("1000.00")))));

        verify(configuracaoRepository, never()).save(any());
    }

    private Cliente cliente() {
        Cliente cliente = new Cliente();
        cliente.setId(7L);
        return cliente;
    }

    private Conta conta() {
        Conta conta = new Conta();
        conta.setId(41L);
        conta.setClienteId(7L);
        return conta;
    }

    private LimitePixConfiguracao configuracao(String diario, String noturno) {
        LimitePixConfiguracao configuracao = new LimitePixConfiguracao();
        configuracao.setContaId(41L);
        configuracao.setLimiteDiario(new BigDecimal(diario));
        configuracao.setLimiteNoturno(new BigDecimal(noturno));
        configuracao.setAtualizadoEm(AGORA);
        return configuracao;
    }
}
