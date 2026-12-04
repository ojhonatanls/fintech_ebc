package br.com.ebc.core.transferencia;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.common.logging.AuditLogger;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.infrastructure.email.KafkaProducerService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransferenciaServiceTest {

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private TransacaoRepository transacaoRepository;

    @Mock
    private KafkaProducerService kafkaProducer;

    @Mock
    private AuditLogger auditLogger;

    @InjectMocks
    private TransferenciaService transferenciaService;

    @AfterEach
    void limparSincronizacaoTransacional() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rejeitaValoresNulosNegativosEComPrecisaoIncompativelAntesDeAcessarContas() {
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", null, "TED"), "titular@ebc.com"));
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", BigDecimal.ZERO, "TED"), "titular@ebc.com"));
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("-0.01"), "TED"),
                "titular@ebc.com"));
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("1.001"), "TED"),
                "titular@ebc.com"));

        verifyNoInteractions(clienteRepository, contaRepository, transacaoRepository, kafkaProducer, auditLogger);
    }

    @Test
    void impedeTransferenciaQuandoContaDeOrigemNaoPertenceAoTitular() {
        Cliente titular = cliente(7L);
        Conta origem = conta(10L, 8L, "1001", 100.00);
        Conta destino = conta(11L, 9L, "2002", 0.00);
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com")).thenReturn(List.of(titular));
        when(contaRepository.findByNumeroInForUpdate(anyList())).thenReturn(List.of(origem, destino));

        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.00"), "TED"),
                "titular@ebc.com"));

        verify(contaRepository, never()).save(any(Conta.class));
        verify(transacaoRepository, never()).save(any(Transacao.class));
        verifyNoInteractions(kafkaProducer);
    }

    @Test
    void transfereValorComDuasCasasEPublicaEventoSomenteAposCommit() {
        Cliente titular = cliente(7L);
        Conta origem = conta(10L, 7L, "1001", 100.10);
        Conta destino = conta(11L, 9L, "2002", 5.00);
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com")).thenReturn(List.of(titular));
        when(contaRepository.findByNumeroInForUpdate(anyList())).thenReturn(List.of(destino, origem));
        when(transacaoRepository.save(any(Transacao.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        TransactionSynchronizationManager.initSynchronization();

        Transacao transacao = transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.10"), " TED "),
                "titular@ebc.com");

        assertEquals(90.00, origem.getSaldo(), 0.000001);
        assertEquals(15.10, destino.getSaldo(), 0.000001);
        assertEquals(new BigDecimal("10.10"), transacao.getValor());
        assertEquals("TED", transacao.getDescricao());
        assertNotNull(transacao.getNossoNumero());
        verify(kafkaProducer, never()).enviarTransacao(any());

        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        verify(kafkaProducer).enviarTransacao(any());
    }

    @Test
    void identificaAJanelaDeManutencaoQueAtravessaAMeiaNoite() {
        assertEquals(true, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(23, 55)));
        assertEquals(true, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(0, 5)));
        assertEquals(false, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(0, 10)));
        assertEquals(false, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(12, 0)));
    }

    private Cliente cliente(Long id) {
        Cliente cliente = new Cliente();
        cliente.setId(id);
        cliente.setEmail("titular@ebc.com");
        return cliente;
    }

    private Conta conta(Long id, Long clienteId, String numero, double saldo) {
        Conta conta = new Conta();
        conta.setId(id);
        conta.setClienteId(clienteId);
        conta.setNumero(numero);
        conta.setSaldo(saldo);
        conta.setStatus("ATIVA");
        return conta;
    }
}
