package br.com.ebc.core.transferencia;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class TransferenciaService {

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Transactional
    public Transacao transferir(TransferenciaRequest req) {
        Conta origem = contaRepository.findByNumero(req.contaOrigem());
        Conta destino = contaRepository.findByNumero(req.contaDestino());

        if (origem == null || destino == null) {
            throw new RuntimeException("Conta nao encontrada");
        }

        if (!origem.getStatus().equals("ATIVA")) {
            throw new RuntimeException("Conta origem inativa");
        }

        if (origem.getSaldo() < req.valor().doubleValue()) {
            throw new RuntimeException("Saldo insuficiente");
        }

        origem.setSaldo(origem.getSaldo() - req.valor().doubleValue());
        destino.setSaldo(destino.getSaldo() + req.valor().doubleValue());

        contaRepository.save(origem);
        contaRepository.save(destino);

        Transacao t = new Transacao();
        t.setContaOrigemId(origem.getId());
        t.setContaDestinoId(destino.getId());
        t.setValor(req.valor());
        t.setTipo("TRANSFERENCIA");
        t.setStatus("CONCLUIDA");
        t.setDescricao(req.descricao());
        t.setCriadoEm(LocalDateTime.now());

        return transacaoRepository.save(t);
    }
}
