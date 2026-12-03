package br.com.ebc.core.transferencia;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.infrastructure.email.KafkaProducerService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class TransferenciaService {

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private KafkaProducerService kafkaProducer;
    
    private final ObjectMapper mapper = new ObjectMapper();

    private static final List<String> BLACKLIST_CPFS = Arrays.asList(
        "00000000000", "11111111111", "12345678900"
    );

    @Transactional
    public Transacao transferir(TransferenciaRequest req) {
        Conta origem = contaRepository.findByNumero(req.contaOrigem());
        Conta destino = contaRepository.findByNumero(req.contaDestino());

        if (origem == null || destino == null) {
            throw new RuntimeException("Conta nao encontrada");
        }

        if (BLACKLIST_CPFS.contains(origem.getClienteId().toString())) {
             throw new RuntimeException("Operacao bloqueada por compliance");
        }

        if (!origem.getStatus().equals("ATIVA")) {
            throw new RuntimeException("Conta origem inativa");
        }

        if (LocalTime.now().isAfter(LocalTime.of(23, 50))) {
            throw new RuntimeException("Transferencias nao permitidas apos 23:50");
        }

        if (req.valor().compareTo(BigDecimal.ZERO) <= 0 || req.valor().compareTo(new BigDecimal("100000")) > 0) {
            throw new RuntimeException("Valor fora dos limites permitidos");
        }

        if (origem.getSaldo() < req.valor().doubleValue()) {
            throw new RuntimeException("Saldo insuficiente");
        }

        double novoSaldoOrigem = origem.getSaldo() - req.valor().doubleValue();
        double novoSaldoDestino = destino.getSaldo() + req.valor().doubleValue();

        origem.setSaldo(novoSaldoOrigem);
        destino.setSaldo(novoSaldoDestino);

        contaRepository.save(origem);
        contaRepository.save(destino);

        Transacao t = new Transacao();
        t.setContaOrigemId(origem.getId());
        t.setContaDestinoId(destino.getId());
        t.setValor(req.valor());
        t.setTipo("TRANSFERENCIA");
        t.setStatus("CONCLUIDA");
        t.setDescricao(req.descricao() != null ? req.descricao() : "Transferencia via app");
        t.setCriadoEm(LocalDateTime.now());
        t.setNossoNumero(String.valueOf(System.currentTimeMillis()));

        Transacao salva = transacaoRepository.save(t);

        try {
            Map<String, Object> evento = new HashMap<>();
            evento.put("transacaoId", salva.getId());
            evento.put("valor", salva.getValor());
            evento.put("origem", origem.getNumero());
            evento.put("destino", destino.getNumero());
            evento.put("timestamp", LocalDateTime.now().toString());
            
            kafkaProducer.enviarTransacao(mapper.writeValueAsString(evento));
        } catch (Exception e) {
            System.err.println("Falha ao enviar evento para Kafka: " + e.getMessage());
        }

        return salva;
    }
}
