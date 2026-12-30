// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.emprestimo;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EmprestimoPagamentoTest {

    @Mock
    private EmprestimoRepository emprestimoRepository;

    @Mock
    private ParcelaRepository parcelaRepository;

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private TransacaoRepository transacaoRepository;

    @Mock
    private LancamentoContabilService lancamentoContabilService;

    @Mock
    private OutboxEventService outboxEventService;

    @InjectMocks
    private EmprestimoService service;

    @Test
    void pagaParcelaDebitaContaERegistraTransacaoUmaVez() {
        Cliente titular = titular();
        Emprestimo emprestimo = emprestimo();
        Parcela parcela = parcela("PENDENTE", "40.25");
        Conta conta = conta("100.50");
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular));
        when(emprestimoRepository.findByIdAndClienteIdForUpdate(10L, 7L))
                .thenReturn(Optional.of(emprestimo));
        when(parcelaRepository.findByIdAndEmprestimoIdForUpdate(20L, 10L))
                .thenReturn(Optional.of(parcela));
        when(contaRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(conta));
        when(transacaoRepository.save(any())).thenAnswer(invocation -> {
            Transacao transacao = invocation.getArgument(0);
            transacao.setId(991L);
            return transacao;
        });
        when(parcelaRepository.countByEmprestimoIdAndStatusIn(
                10L, List.of("PENDENTE", "ATRASADO"))).thenReturn(0L);

        PagamentoParcelaResponse response = service.pagarParcela(10L, 20L, "cliente@ebc.com");

        assertEquals(new BigDecimal("60.25"), conta.getSaldo());
        assertEquals("PAGO", parcela.getStatus());
        assertEquals("QUITADO", emprestimo.getStatus());
        assertEquals(991L, response.transacaoId());
        Transacao transacao = transacaoRepositoryArgument();
        assertEquals("PAGAMENTO_PARCELA", transacao.getTipo());
        assertEquals(20L, transacao.getParcelaId());
        verify(emprestimoRepository).save(emprestimo);
    }

    @Test
    void repeticaoDoPagamentoRetornaTransacaoSemDebitarNovamente() {
        Cliente titular = titular();
        Parcela parcela = parcela("PAGO", "40.25");
        parcela.setId(20L);
        Transacao transacaoExistente = new Transacao();
        transacaoExistente.setId(991L);
        transacaoExistente.setValor(new BigDecimal("40.25"));
        transacaoExistente.setStatus("CONCLUIDA");
        transacaoExistente.setCriadoEm(LocalDateTime.now());
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular));
        when(emprestimoRepository.findByIdAndClienteIdForUpdate(10L, 7L))
                .thenReturn(Optional.of(emprestimo()));
        when(parcelaRepository.findByIdAndEmprestimoIdForUpdate(20L, 10L))
                .thenReturn(Optional.of(parcela));
        when(transacaoRepository.findByParcelaId(20L)).thenReturn(Optional.of(transacaoExistente));

        PagamentoParcelaResponse response = service.pagarParcela(10L, 20L, "cliente@ebc.com");

        org.junit.jupiter.api.Assertions.assertTrue(response.jaProcessado());
        assertEquals(991L, response.transacaoId());
        verify(contaRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void rejeitaParcelaDeEmprestimoDeOutroCliente() {
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(emprestimoRepository.findByIdAndClienteIdForUpdate(10L, 7L)).thenReturn(Optional.empty());

        assertThrows(BusinessException.class,
                () -> service.pagarParcela(10L, 20L, "cliente@ebc.com"));

        verify(parcelaRepository, never()).findByIdAndEmprestimoIdForUpdate(any(), any());
    }

    @Test
    void saldoInsuficienteNaoAlteraContaNemParcela() {
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(emprestimoRepository.findByIdAndClienteIdForUpdate(10L, 7L))
                .thenReturn(Optional.of(emprestimo()));
        when(parcelaRepository.findByIdAndEmprestimoIdForUpdate(20L, 10L))
                .thenReturn(Optional.of(parcela("PENDENTE", "40.25")));
        when(contaRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(conta("10.00")));

        assertThrows(BusinessException.class,
                () -> service.pagarParcela(10L, 20L, "cliente@ebc.com"));

        verify(contaRepository, never()).save(any());
        verify(parcelaRepository, never()).save(any());
        verify(transacaoRepository, never()).save(any());
    }

    @Test
    void listaParcelasSomenteDepoisDeValidarTitularidadeDoEmprestimo() {
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(emprestimoRepository.findByIdAndClienteId(10L, 7L))
                .thenReturn(Optional.of(emprestimo()));
        when(parcelaRepository.findByEmprestimoIdOrderByNumeroParcela(10L))
                .thenReturn(List.of(parcela("PENDENTE", "40.25")));

        assertEquals(1, service.listarParcelas(10L, "cliente@ebc.com").size());
    }

    private Transacao transacaoRepositoryArgument() {
        org.mockito.ArgumentCaptor<Transacao> captor = org.mockito.ArgumentCaptor.forClass(Transacao.class);
        verify(transacaoRepository).save(captor.capture());
        return captor.getValue();
    }

    private Cliente titular() {
        Cliente cliente = new Cliente();
        cliente.setId(7L);
        cliente.setEmail("cliente@ebc.com");
        return cliente;
    }

    private Emprestimo emprestimo() {
        Emprestimo emprestimo = new Emprestimo();
        emprestimo.setId(10L);
        emprestimo.setClienteId(7L);
        emprestimo.setContaId(31L);
        emprestimo.setStatus("APROVADO");
        return emprestimo;
    }

    private Parcela parcela(String status, String valor) {
        Parcela parcela = new Parcela();
        parcela.setId(20L);
        parcela.setEmprestimoId(10L);
        parcela.setNumeroParcela(1);
        parcela.setValor(new BigDecimal(valor));
        parcela.setDataVencimento(LocalDate.now().minusDays(1));
        parcela.setStatus(status);
        return parcela;
    }

    private Conta conta(String saldo) {
        Conta conta = new Conta();
        conta.setId(31L);
        conta.setClienteId(7L);
        conta.setStatus("ATIVA");
        conta.setSaldo(new BigDecimal(saldo));
        return conta;
    }
}
