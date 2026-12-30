// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.transacao.Transacao;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LancamentoContabilServiceTest {

    @Mock
    private LancamentoContabilRepository lancamentoRepository;

    @InjectMocks
    private LancamentoContabilService service;

    @Test
    void registraDebitoECreditoEquilibradosParaTransferencia() {
        when(lancamentoRepository.existsByTransacaoId(41L)).thenReturn(false);

        service.registrarTransferencia(
                transacao(41L), conta(10L), conta(20L), new BigDecimal("125.40"));

        verify(lancamentoRepository).saveAll(argThat(lancamentos -> {
            var iterator = lancamentos.iterator();
            if (!iterator.hasNext()) {
                return false;
            }
            LancamentoContabil debito = iterator.next();
            if (!iterator.hasNext()) {
                return false;
            }
            LancamentoContabil credito = iterator.next();
            return !iterator.hasNext()
                    && "DEBITO".equals(debito.getLado())
                    && "CREDITO".equals(credito.getLado())
                    && debito.getValor().compareTo(credito.getValor()) == 0
                    && debito.getValor().compareTo(new BigDecimal("125.40")) == 0
                    && debito.getContaId().equals(10L)
                    && credito.getContaId().equals(20L);
        }));
    }

    @Test
    void normalizaEscalaSemArredondarERejeitaPrecisaoMonetariaExcedente() {
        when(lancamentoRepository.existsByTransacaoId(41L)).thenReturn(false);
        service.registrarOperacaoContabil(
                transacao(41L), new BigDecimal("12.000"), "CAIXA", "DEPOSITOS_CLIENTES");

        verify(lancamentoRepository).saveAll(argThat(lancamentos -> {
            var iterator = lancamentos.iterator();
            return iterator.hasNext()
                    && iterator.next().getValor().equals(new BigDecimal("12.00"));
        }));

        assertThrows(BusinessException.class, () -> service.registrarOperacaoContabil(
                transacao(42L), new BigDecimal("12.001"), "CAIXA", "DEPOSITOS_CLIENTES"));
        verify(lancamentoRepository, never()).saveAll(argThat(lancamentos ->
                lancamentos.iterator().hasNext()
                        && lancamentos.iterator().next().getTransacaoId().equals(42L)));
    }

    @Test
    void naoDuplicaLancamentosParaTransacaoJaContabilizada() {
        when(lancamentoRepository.existsByTransacaoId(41L)).thenReturn(true);

        assertThrows(BusinessException.class, () -> service.registrarTransferencia(
                transacao(41L), conta(10L), conta(20L), new BigDecimal("125.40")));

        verify(lancamentoRepository, never()).saveAll(argThat(lancamentos -> true));
    }

    private Transacao transacao(Long id) {
        Transacao transacao = new Transacao();
        transacao.setId(id);
        return transacao;
    }

    private Conta conta(Long id) {
        Conta conta = new Conta();
        conta.setId(id);
        return conta;
    }
}
