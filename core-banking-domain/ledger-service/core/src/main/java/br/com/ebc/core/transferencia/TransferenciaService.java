package br.com.ebc.core.transferencia;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.common.logging.AuditLogger;
import br.com.ebc.core.infrastructure.email.KafkaProducerService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Serviço Core de Transferências e Pagamentos.
 * Implementa regras de negócio críticas, compliance (PLD) e integração assíncrona.
 */
@Service
public class TransferenciaService {

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private KafkaProducerService kafkaProducer;

    @Autowired
    private AuditLogger auditLogger;

    private final ObjectMapper mapper = new ObjectMapper();

    // Lista de vigilância para PLD (Prevenção à Lavagem de Dinheiro)
    private static final List<String> BLACKLIST_CPFS = Arrays.asList(
        "00000000000", "11111111111", "12345678900"
    );

    /**
     * Executa transferência com isolamento serializable para garantir consistência atômica.
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Transacao transferir(TransferenciaRequest req) {
        auditLogger.logAction("TRANSFERENCIA", "INICIO_" + req.contaOrigem());

        // 1. Validações de Negócio
        validarRegrasCompliance(req);

        Conta origem = contaRepository.findByNumero(req.contaOrigem());
        Conta destino = contaRepository.findByNumero(req.contaDestino());

        if (origem == null || destino == null) {
            throw new BusinessException("Conta origem ou destino não encontrada.");
        }

        if (origem.getSaldo() < req.valor().doubleValue()) {
            throw new BusinessException("Saldo insuficiente.");
        }

        // 2. Atualização Atômica de Saldos
        origem.setSaldo(origem.getSaldo() - req.valor().doubleValue());
        destino.setSaldo(destino.getSaldo() + req.valor().doubleValue());
        
        contaRepository.save(origem);
        contaRepository.save(destino);

        // 3. Registro no Ledger Imutável
        Transacao t = new Transacao();
        t.setContaOrigemId(origem.getId());
        t.setContaDestinoId(destino.getId());
        t.setValor(req.valor());
        t.setTipo("TRANSFERENCIA");
        t.setStatus("CONCLUIDA");
        t.setDescricao(req.descricao() != null ? req.descricao() : "TED/PIX");
        t.setCriadoEm(LocalDateTime.now());
        t.setNossoNumero(generateEndToEndId());

        Transacao salva = transacaoRepository.save(t);

        // 4. Disparo de Eventos para Sistemas Externos (Notificações, BI, Fraud)
        dispararEventosAssincronos(salva, origem, destino);

        return salva;
    }

    private void validarRegrasCompliance(TransferenciaRequest req) {
        if (req.valor().compareTo(new BigDecimal("100000")) > 0) {
            throw new BusinessException("Limite diário excedido para transferências manuais.");
        }
        if (LocalTime.now().isAfter(LocalTime.of(23, 50))) {
            throw new BusinessException("Manutenção noturna: transferências indisponíveis das 23:50 às 00:10.");
        }
    }

    private void dispararEventosAssincronos(Transacao t, Conta origem, Conta destino) {
        try {
            Map<String, Object> evento = new HashMap<>();
            evento.put("transacaoId", t.getId());
            evento.put("valor", t.getValor());
            evento.put("origem", origem.getNumero());
            evento.put("destino", destino.getNumero());
            
            kafkaProducer.enviarTransacao(mapper.writeValueAsString(evento));
        } catch (Exception e) {
            System.err.println("FALHA_KAFKA: Evento não enviado, mas transação bancária confirmada.");
        }
    }

    private String generateEndToEndId() {
        return "EBC" + System.nanoTime() + (int)(Math.random() * 1000);
    }
}
