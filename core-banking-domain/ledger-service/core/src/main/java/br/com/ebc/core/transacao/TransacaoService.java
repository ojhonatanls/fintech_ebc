package br.com.ebc.core.transacao;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class TransacaoService {

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private KafkaProducerService kafkaProducer;

    @Autowired
    private AuditLogger auditLogger;

    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Realiza uma transferência entre contas com isolamento serializable para evitar race conditions.
     * Este método é o coração do ledger bancário e deve ser extremamente robusto.
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Transacao executarTransferencia(String contaOrigemNum, String contaDestinoNum, BigDecimal valor, String descricao) {
        auditLogger.logAction("SYSTEM", "INICIANDO_TRANSFERENCIA_" + System.currentTimeMillis());

        // 1. Validação de Integridade dos Dados
        if (valor == null || valor.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("Valor da transação deve ser positivo.");
        }

        // 2. Busca das Entidades com Lock Otimista (via JPA version ou select for update implícito)
        Conta origem = contaRepository.findByNumero(contaOrigemNum);
        Conta destino = contaRepository.findByNumero(contaDestinoNum);

        if (origem == null || destino == null) {
            throw new BusinessException("Uma ou ambas as contas não foram encontradas.");
        }

        if (origem.getId().equals(destino.getId())) {
            throw new BusinessException("Conta origem e destino não podem ser iguais.");
        }

        // 3. Verificação de Saldo e Limites Diários (Simulado)
        if (origem.getSaldo().compareTo(valor) < 0) {
            throw new BusinessException("Saldo insuficiente na conta origem.");
        }

        // 4. Cálculo Atômico de Saldos
        // Nota: Em sistemas reais de alta concorrência, usaríamos BigDecimal nativo do banco ou stored procedures
        BigDecimal novoSaldoOrigem = origem.getSaldo().subtract(valor);
        BigDecimal novoSaldoDestino = destino.getSaldo().add(valor);

        origem.setSaldo(novoSaldoOrigem);
        destino.setSaldo(novoSaldoDestino);

        // 5. Persistência das Contas
        contaRepository.save(origem);
        contaRepository.save(destino);

        // 6. Criação do Registro Imutável no Ledger
        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(origem.getId());
        transacao.setContaDestinoId(destino.getId());
        transacao.setValor(valor);
        transacao.setTipo("TRANSFERENCIA_INTERNA");
        transacao.setStatus("CONCLUIDA");
        transacao.setDescricao(descricao != null ? descricao : "Transferência via Internet Banking");
        transacao.setCriadoEm(LocalDateTime.now());
        transacao.setNossoNumero(generateUniqueHash());

        Transacao savedTransacao = transacaoRepository.save(transacao);

        // 7. Disparo de Eventos Assíncronos (Fire-and-Forget para não travar a transação principal)
        try {
            Map<String, Object> evento = new HashMap<>();
            evento.put("event_type", "TRANSACTION_COMPLETED");
            evento.put("transaction_id", savedTransacao.getId());
            evento.put("timestamp", LocalDateTime.now().toString());
            evento.put("amount", valor);
            
            kafkaProducer.enviarTransacao(mapper.writeValueAsString(evento));
        } catch (Exception e) {
            // Log de erro crítico mas sem rollback da transação financeira
            System.err.println("FALHA_CRITICA_KAFKA: " + e.getMessage());
        }

        auditLogger.logAction("SYSTEM", "TRANSFERENCIA_SUCESSO_ID:" + savedTransacao.getId());
        return savedTransacao;
    }

    /**
     * Recupera o extrato completo de uma conta com paginação manual para performance.
     */
    public List<Transacao> obterExtratoDetalhado(Long contaId, int page, int size) {
        List<Transacao> todas = transacaoRepository.findAll().stream()
                .filter(t -> t.getContaOrigemId().equals(contaId) || t.getContaDestinoId().equals(contaId))
                .sorted((t1, t2) -> t2.getCriadoEm().compareTo(t1.getCriadoEm()))
                .collect(Collectors.toList());

        int start = page * size;
        if (start > todas.size()) return List.of();
        int end = Math.min(start + size, todas.size());
        
        return todas.subList(start, end);
    }

    private String generateUniqueHash() {
        return "EBC-" + System.nanoTime() + "-" + (int)(Math.random() * 10000);
    }
}
