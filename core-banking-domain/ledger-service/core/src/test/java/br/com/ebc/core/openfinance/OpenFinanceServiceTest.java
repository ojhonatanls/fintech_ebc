// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.openfinance;

import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.cliente.Cliente;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OpenFinanceServiceTest {

    @Mock
    private ConsentimentoOpenFinanceRepository consentimentoRepository;

    @Mock
    private ClienteRepository clienteRepository;

    @InjectMocks
    private OpenFinanceService service;

    @Test
    void criaConsentimentoAtivoComPrazoDeValidade() {
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndInstituicaoDestinoAndStatusAndDataExpiracaoLessThanEqual(
                any(), any(), any(), any())).thenReturn(List.of());
        when(consentimentoRepository.existsByClienteIdAndInstituicaoDestinoAndStatus(
                42L, "Banco Parceiro", ConsentimentoOpenFinance.STATUS_ATIVO)).thenReturn(false);
        when(consentimentoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ConsentimentoOpenFinance consentimento =
                service.criarConsentimento(42L, "cliente@ebc.com", " Banco Parceiro ");

        assertEquals(42L, consentimento.getClienteId());
        assertEquals("Banco Parceiro", consentimento.getInstituicaoDestino());
        assertEquals("ACCOUNTS_BASIC", consentimento.getEscopos());
        assertEquals(ConsentimentoOpenFinance.STATUS_ATIVO, consentimento.getStatus());
        assertNotNull(consentimento.getConsentimentoId());
        assertEquals(90, java.time.Duration.between(
                consentimento.getDataSolicitacao(), consentimento.getDataExpiracao()).toDays());
    }

    @Test
    void impedeMaisDeUmConsentimentoAtivoParaMesmaInstituicao() {
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndInstituicaoDestinoAndStatusAndDataExpiracaoLessThanEqual(
                any(), any(), any(), any())).thenReturn(List.of());
        when(consentimentoRepository.existsByClienteIdAndInstituicaoDestinoAndStatus(
                42L, "Banco Parceiro", ConsentimentoOpenFinance.STATUS_ATIVO)).thenReturn(true);

        assertThrows(BusinessException.class,
                () -> service.criarConsentimento(42L, "cliente@ebc.com", "Banco Parceiro"));

        verify(consentimentoRepository, never()).save(any());
    }

    @Test
    void usuarioNaoConsultaConsentimentoDeOutroCliente() {
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));

        assertThrows(BusinessException.class,
                () -> service.listarConsentimentos(42L, "outra.pessoa@ebc.com"));

        verify(consentimentoRepository, never()).findByClienteIdOrderByDataSolicitacaoDesc(42L);
    }

    @Test
    void renovaConsentimentoExpiradoDaMesmaInstituicao() {
        Cliente cliente = cliente("cliente@ebc.com");
        ConsentimentoOpenFinance expirado = new ConsentimentoOpenFinance();
        expirado.setStatus(ConsentimentoOpenFinance.STATUS_ATIVO);
        expirado.setDataExpiracao(LocalDateTime.now().minusMinutes(1));
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente));
        when(consentimentoRepository.findByClienteIdAndInstituicaoDestinoAndStatusAndDataExpiracaoLessThanEqual(
                any(), any(), any(), any())).thenReturn(List.of(expirado));
        when(consentimentoRepository.existsByClienteIdAndInstituicaoDestinoAndStatus(
                42L, "Banco Parceiro", ConsentimentoOpenFinance.STATUS_ATIVO)).thenReturn(false);
        when(consentimentoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ConsentimentoOpenFinance novo =
                service.criarConsentimento(42L, "cliente@ebc.com", "Banco Parceiro");

        assertEquals(ConsentimentoOpenFinance.STATUS_EXPIRADO, expirado.getStatus());
        assertEquals(ConsentimentoOpenFinance.STATUS_ATIVO, novo.getStatus());
        verify(consentimentoRepository).saveAll(anyList());
    }

    @Test
    void revogaConsentimentoDoClienteERegistraData() {
        UUID consentimentoId = UUID.randomUUID();
        ConsentimentoOpenFinance consentimento = new ConsentimentoOpenFinance();
        consentimento.setStatus(ConsentimentoOpenFinance.STATUS_ATIVO);
        consentimento.setDataExpiracao(LocalDateTime.now().plusDays(1));
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndConsentimentoId(42L, consentimentoId))
                .thenReturn(Optional.of(consentimento));

        service.revogarConsentimento(42L, "cliente@ebc.com", consentimentoId);

        assertEquals(ConsentimentoOpenFinance.STATUS_REVOGADO, consentimento.getStatus());
        assertNotNull(consentimento.getDataRevogacao());
        verify(consentimentoRepository).save(consentimento);
    }

    @Test
    void criaConsentimentoComEscoposNormalizadosEOrdenados() {
        prepararCriacaoDeConsentimento();

        ConsentimentoOpenFinance consentimento = service.criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro",
                List.of("investments", " accounts_transactions ", "INVESTMENTS"));

        assertEquals(
                "ACCOUNTS_TRANSACTIONS,INVESTMENTS",
                consentimento.getEscopos());
        assertEquals(
                List.of("ACCOUNTS_TRANSACTIONS", "INVESTMENTS"),
                consentimento.listarEscopos());
        assertTrue(consentimento.possuiEscopo(EscopoOpenFinance.INVESTMENTS));
        verify(consentimentoRepository).save(consentimento);
    }

    @Test
    void aceitaCatalogoCompletoDeEscoposEmOrdemCanonica() {
        prepararCriacaoDeConsentimento();

        ConsentimentoOpenFinance consentimento = service.criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro",
                List.of(
                        "LOANS",
                        "CREDIT_CARD_TRANSACTIONS",
                        "ACCOUNTS_BASIC",
                        "INVESTMENTS",
                        "CREDIT_CARDS",
                        "ACCOUNTS_BALANCES",
                        "ACCOUNTS_TRANSACTIONS"));

        assertEquals(
                "ACCOUNTS_BALANCES,ACCOUNTS_BASIC,ACCOUNTS_TRANSACTIONS,"
                        + "CREDIT_CARDS,CREDIT_CARD_TRANSACTIONS,INVESTMENTS,LOANS",
                consentimento.getEscopos());
        assertEquals(7, consentimento.listarEscopos().size());
    }

    @Test
    void rejeitaConsentimentoSemEscopos() {
        prepararCliente();

        assertThrows(BusinessException.class, () -> service.criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro",
                List.of()));

        verify(consentimentoRepository, never()).save(any());
    }

    @Test
    void rejeitaListaNulaDeEscopos() {
        prepararCliente();

        assertThrows(BusinessException.class, () -> service.criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro",
                null));

        verify(consentimentoRepository, never()).save(any());
    }

    @Test
    void rejeitaEscopoDesconhecidoSemCriarConsentimento() {
        prepararCliente();

        BusinessException erro = assertThrows(
                BusinessException.class,
                () -> service.criarConsentimento(
                        42L,
                        "cliente@ebc.com",
                        "Banco Parceiro",
                        List.of("ACCOUNTS_BASIC", "PASSWORDS")));

        assertEquals("Escopo Open Finance nao suportado", erro.getMessage());
        verify(consentimentoRepository, never()).save(any());
        verify(consentimentoRepository, never()).existsByClienteIdAndInstituicaoDestinoAndStatus(
                any(), any(), any());
    }

    @Test
    void naoCriaConsentimentoQuandoInstituicaoExcedeLimite() {
        prepararCliente();

        assertThrows(BusinessException.class, () -> service.criarConsentimento(
                42L,
                "cliente@ebc.com",
                "I".repeat(121),
                List.of("ACCOUNTS_BASIC")));

        verify(consentimentoRepository, never()).save(any());
    }

    @Test
    void autorizaEscopoConcedidoPorConsentimentoAtivo() {
        UUID consentimentoId = UUID.randomUUID();
        ConsentimentoOpenFinance consentimento = consentimentoAtivo(
                "ACCOUNTS_BASIC,INVESTMENTS");
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndConsentimentoId(42L, consentimentoId))
                .thenReturn(Optional.of(consentimento));

        ConsentimentoOpenFinance autorizado = service.autorizarAcesso(
                42L,
                "cliente@ebc.com",
                consentimentoId,
                " investments ");

        assertEquals(consentimento, autorizado);
        verify(consentimentoRepository, never()).save(any());
    }

    @Test
    void negaEscopoQueNaoFoiConcedido() {
        UUID consentimentoId = UUID.randomUUID();
        ConsentimentoOpenFinance consentimento = consentimentoAtivo("ACCOUNTS_BASIC");
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndConsentimentoId(42L, consentimentoId))
                .thenReturn(Optional.of(consentimento));

        BusinessException erro = assertThrows(
                BusinessException.class,
                () -> service.autorizarAcesso(
                        42L,
                        "cliente@ebc.com",
                        consentimentoId,
                        "INVESTMENTS"));

        assertEquals("Consentimento nao autoriza o escopo solicitado", erro.getMessage());
        verify(consentimentoRepository, never()).save(any());
    }

    @Test
    void rejeitaEscopoInvalidoAntesDeConsultarConsentimento() {
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));

        assertThrows(
                BusinessException.class,
                () -> service.autorizarAcesso(
                        42L,
                        "cliente@ebc.com",
                        UUID.randomUUID(),
                        "PASSWORDS"));

        verify(consentimentoRepository, never())
                .findByClienteIdAndConsentimentoId(any(), any());
    }

    @Test
    void marcaConsentimentoExpiradoAoNegarAcesso() {
        UUID consentimentoId = UUID.randomUUID();
        ConsentimentoOpenFinance consentimento = consentimentoAtivo("ACCOUNTS_BASIC");
        consentimento.setDataExpiracao(LocalDateTime.now().minusSeconds(1));
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndConsentimentoId(42L, consentimentoId))
                .thenReturn(Optional.of(consentimento));

        BusinessException erro = assertThrows(
                BusinessException.class,
                () -> service.autorizarAcesso(
                        42L,
                        "cliente@ebc.com",
                        consentimentoId,
                        "ACCOUNTS_BASIC"));

        assertEquals("Consentimento expirado", erro.getMessage());
        assertEquals(ConsentimentoOpenFinance.STATUS_EXPIRADO, consentimento.getStatus());
        verify(consentimentoRepository).save(consentimento);
    }

    @Test
    void negaAcessoAConsentimentoRevogado() {
        UUID consentimentoId = UUID.randomUUID();
        ConsentimentoOpenFinance consentimento = consentimentoAtivo("ACCOUNTS_BASIC");
        consentimento.setStatus(ConsentimentoOpenFinance.STATUS_REVOGADO);
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndConsentimentoId(42L, consentimentoId))
                .thenReturn(Optional.of(consentimento));

        BusinessException erro = assertThrows(
                BusinessException.class,
                () -> service.autorizarAcesso(
                        42L,
                        "cliente@ebc.com",
                        consentimentoId,
                        "ACCOUNTS_BASIC"));

        assertEquals("Consentimento nao esta ativo", erro.getMessage());
        verify(consentimentoRepository, never()).save(any());
    }

    @Test
    void negaAcessoQuandoConsentimentoPertenceAOutroCliente() {
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));

        assertThrows(
                BusinessException.class,
                () -> service.autorizarAcesso(
                        42L,
                        "outra.pessoa@ebc.com",
                        UUID.randomUUID(),
                        "ACCOUNTS_BASIC"));

        verify(consentimentoRepository, never())
                .findByClienteIdAndConsentimentoId(any(), any());
    }

    @Test
    void retornaErroQuandoConsentimentoNaoExiste() {
        UUID consentimentoId = UUID.randomUUID();
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
        when(consentimentoRepository.findByClienteIdAndConsentimentoId(42L, consentimentoId))
                .thenReturn(Optional.empty());

        BusinessException erro = assertThrows(
                BusinessException.class,
                () -> service.autorizarAcesso(
                        42L,
                        "cliente@ebc.com",
                        consentimentoId,
                        "ACCOUNTS_BASIC"));

        assertEquals("Consentimento nao encontrado", erro.getMessage());
    }

    @Test
    void titularNaoPodeAutorizarEscopoDeOutroCliente() {
        UUID consentimentoId = UUID.randomUUID();
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));

        assertThrows(
                BusinessException.class,
                () -> service.autorizarAcesso(
                        42L,
                        "outra.pessoa@ebc.com",
                        consentimentoId,
                        "ACCOUNTS_BASIC"));

        verify(consentimentoRepository, never())
                .findByClienteIdAndConsentimentoId(any(), any());
    }

    @Test
    void listaEscoposAusentesComoColecaoVazia() {
        ConsentimentoOpenFinance consentimento = new ConsentimentoOpenFinance();

        assertEquals(List.of(), consentimento.listarEscopos());
        assertFalse(consentimento.possuiEscopo(EscopoOpenFinance.ACCOUNTS_BASIC));

        consentimento.setEscopos(" , ");

        assertEquals(List.of(), consentimento.listarEscopos());
    }

    @Test
    void interpretaEscoposSemDiferenciarCaixaOuEspacosExternos() {
        assertEquals(
                EscopoOpenFinance.ACCOUNTS_TRANSACTIONS,
                EscopoOpenFinance.interpretar(" accounts_transactions "));
    }

    private void prepararCriacaoDeConsentimento() {
        prepararCliente();
        when(consentimentoRepository.findByClienteIdAndInstituicaoDestinoAndStatusAndDataExpiracaoLessThanEqual(
                any(), any(), any(), any())).thenReturn(List.of());
        when(consentimentoRepository.existsByClienteIdAndInstituicaoDestinoAndStatus(
                42L, "Banco Parceiro", ConsentimentoOpenFinance.STATUS_ATIVO)).thenReturn(false);
        when(consentimentoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void prepararCliente() {
        when(clienteRepository.findById(42L)).thenReturn(Optional.of(cliente("cliente@ebc.com")));
    }

    private ConsentimentoOpenFinance consentimentoAtivo(String escopos) {
        ConsentimentoOpenFinance consentimento = new ConsentimentoOpenFinance();
        consentimento.setStatus(ConsentimentoOpenFinance.STATUS_ATIVO);
        consentimento.setEscopos(escopos);
        consentimento.setDataExpiracao(LocalDateTime.now().plusDays(1));
        return consentimento;
    }

    private Cliente cliente(String email) {
        Cliente cliente = new Cliente();
        cliente.setEmail(email);
        return cliente;
    }
}
