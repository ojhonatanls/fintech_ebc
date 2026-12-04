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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    private Cliente cliente(String email) {
        Cliente cliente = new Cliente();
        cliente.setEmail(email);
        return cliente;
    }
}
