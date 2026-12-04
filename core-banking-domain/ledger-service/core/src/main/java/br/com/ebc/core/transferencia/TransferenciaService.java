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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class TransferenciaService {

    private static final Logger logger = LoggerFactory.getLogger(TransferenciaService.class);
    private static final ZoneId FUSO_BRASIL = ZoneId.of("America/Sao_Paulo");
    private static final BigDecimal LIMITE_TRANSFERENCIA_MANUAL = new BigDecimal("100000.00");
    private static final LocalTime INICIO_MANUTENCAO = LocalTime.of(23, 50);
    private static final LocalTime FIM_MANUTENCAO = LocalTime.of(0, 10);

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private KafkaProducerService kafkaProducer;

    @Autowired
    private AuditLogger auditLogger;

    private final ObjectMapper mapper = new ObjectMapper();

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Transacao transferir(TransferenciaRequest req, String emailTitular) {
        String contaOrigemNumero = validarNumeroConta(req == null ? null : req.contaOrigem());
        String contaDestinoNumero = validarNumeroConta(req == null ? null : req.contaDestino());
        if (contaOrigemNumero.equals(contaDestinoNumero)) {
            throw new BusinessException("A conta de origem e destino devem ser diferentes.");
        }

        BigDecimal valor = validarValor(req == null ? null : req.valor());
        validarRegrasCompliance(valor);
        Cliente titular = localizarTitular(emailTitular);

        List<Conta> contas = contaRepository.findByNumeroInForUpdate(
                List.of(contaOrigemNumero, contaDestinoNumero));
        Conta origem = buscarContaUnica(contas, contaOrigemNumero);
        Conta destino = buscarContaUnica(contas, contaDestinoNumero);

        if (!Objects.equals(titular.getId(), origem.getClienteId())) {
            throw new BusinessException("Conta de origem não pertence ao titular autenticado.");
        }
        if (!"ATIVA".equals(origem.getStatus()) || !"ATIVA".equals(destino.getStatus())) {
            throw new BusinessException("Transferências exigem contas ativas.");
        }

        BigDecimal saldoOrigem = saldoMonetario(origem);
        BigDecimal saldoDestino = saldoMonetario(destino);
        if (saldoOrigem.compareTo(valor) < 0) {
            throw new BusinessException("Saldo insuficiente.");
        }

        auditLogger.logAction("TRANSFERENCIA", "SOLICITACAO");
        origem.setSaldo(saldoOrigem.subtract(valor).doubleValue());
        destino.setSaldo(saldoDestino.add(valor).doubleValue());
        contaRepository.save(origem);
        contaRepository.save(destino);

        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(origem.getId());
        transacao.setContaDestinoId(destino.getId());
        transacao.setValor(valor);
        transacao.setTipo("TRANSFERENCIA");
        transacao.setStatus("CONCLUIDA");
        transacao.setDescricao(req.descricao() == null ? "TED/PIX" : req.descricao().trim());
        transacao.setCriadoEm(LocalDateTime.now(FUSO_BRASIL));
        transacao.setNossoNumero(generateEndToEndId());

        Transacao salva = transacaoRepository.save(transacao);
        agendarEventoAposCommit(salva, origem, destino);
        return salva;
    }

    private String validarNumeroConta(String numero) {
        if (numero == null || numero.isBlank()) {
            throw new BusinessException("As contas de origem e destino devem ser informadas.");
        }
        return numero.trim();
    }

    private BigDecimal validarValor(BigDecimal valorInformado) {
        if (valorInformado == null || valorInformado.signum() <= 0) {
            throw new BusinessException("O valor da transferência deve ser positivo.");
        }
        try {
            return valorInformado.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException("O valor da transferência deve ter no máximo duas casas decimais.");
        }
    }

    private void validarRegrasCompliance(BigDecimal valor) {
        if (valor.compareTo(LIMITE_TRANSFERENCIA_MANUAL) > 0) {
            throw new BusinessException("Limite máximo excedido para transferências manuais.");
        }
        if (janelaManutencaoAtiva(LocalTime.now(FUSO_BRASIL))) {
            throw new BusinessException(
                    "Manutenção noturna: transferências indisponíveis das 23:50 às 00:10.");
        }
    }

    static boolean janelaManutencaoAtiva(LocalTime hora) {
        return !hora.isBefore(INICIO_MANUTENCAO) || hora.isBefore(FIM_MANUTENCAO);
    }

    private Cliente localizarTitular(String emailTitular) {
        if (emailTitular == null || emailTitular.isBlank()) {
            throw new BusinessException("Titular não autenticado.");
        }
        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(emailTitular.trim());
        if (titulares.size() != 1) {
            throw new BusinessException("Titular não encontrado ou cadastro inconsistente.");
        }
        return titulares.get(0);
    }

    private Conta buscarContaUnica(List<Conta> contas, String numero) {
        List<Conta> encontradas = contas.stream()
                .filter(conta -> numero.equals(conta.getNumero()))
                .toList();
        if (encontradas.size() != 1) {
            throw new BusinessException("Conta não encontrada ou cadastro inconsistente.");
        }
        return encontradas.get(0);
    }

    private BigDecimal saldoMonetario(Conta conta) {
        if (!Double.isFinite(conta.getSaldo()) || conta.getSaldo() < 0) {
            throw new BusinessException("Saldo da conta indisponível para transferência.");
        }
        return BigDecimal.valueOf(conta.getSaldo()).setScale(2, RoundingMode.HALF_UP);
    }

    private void agendarEventoAposCommit(Transacao transacao, Conta origem, Conta destino) {
        Map<String, Object> evento = new HashMap<>();
        evento.put("transacaoId", transacao.getId());
        evento.put("valor", transacao.getValor());
        evento.put("origem", origem.getNumero());
        evento.put("destino", destino.getNumero());

        final String mensagem;
        try {
            mensagem = mapper.writeValueAsString(evento);
        } catch (JsonProcessingException e) {
            throw new BusinessException("Não foi possível preparar o evento da transferência.");
        }

        Runnable publicar = () -> {
            try {
                kafkaProducer.enviarTransacao(mensagem);
            } catch (RuntimeException e) {
                logger.error("Falha ao publicar evento da transação {}", transacao.getId(), e);
            }
        };

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publicar.run();
                }
            });
        } else {
            publicar.run();
        }
    }

    private String generateEndToEndId() {
        return "EBC" + UUID.randomUUID().toString().replace("-", "");
    }
}
