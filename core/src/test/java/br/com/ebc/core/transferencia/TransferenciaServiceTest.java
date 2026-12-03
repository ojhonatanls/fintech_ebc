package br.com.ebc.core.transferencia;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransferenciaServiceTest {

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private TransacaoRepository transacaoRepository;

    @InjectMocks
    private TransferenciaService service;

    @Test
    void transfereComSucesso() {
        Conta origem = novaConta(1L, "111", 100.0);
        Conta destino = novaConta(2L, "222", 50.0);

        when(contaRepository.findByNumero("111")).thenReturn(origem);
        when(contaRepository.findByNumero("222")).thenReturn(destino);
        when(transacaoRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        service.transferir(new TransferenciaRequest("111", "222", new BigDecimal("30.00"), "teste"));

        assertEquals(70.0, origem.getSaldo());
        assertEquals(80.0, destino.getSaldo());
    }

    private Conta novaConta(Long id, String numero, double saldo) {
        Conta c = new Conta();
        c.setId(id);
        c.setNumero(numero);
        c.setSaldo(saldo);
        c.setStatus("ATIVA");
        return c;
    }
}
