package br.com.ebc.core.limite;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Service
public class LimitePixConfiguracaoService {

    static final BigDecimal LIMITE_DIARIO_PADRAO = new BigDecimal("20000.00");
    static final BigDecimal LIMITE_NOTURNO_PADRAO = new BigDecimal("1000.00");
    private static final ZoneId FUSO_PIX = ZoneId.of("America/Sao_Paulo");
    private static final int PRAZO_AUMENTO_HORAS = 24;

    private final ClienteRepository clienteRepository;
    private final ContaRepository contaRepository;
    private final LimitePixConfiguracaoRepository configuracaoRepository;
    private Clock clock = Clock.system(FUSO_PIX);

    public LimitePixConfiguracaoService(
            ClienteRepository clienteRepository,
            ContaRepository contaRepository,
            LimitePixConfiguracaoRepository configuracaoRepository) {
        this.clienteRepository = clienteRepository;
        this.contaRepository = contaRepository;
        this.configuracaoRepository = configuracaoRepository;
    }

    @Transactional
    public LimitePixResponse consultar(String emailTitular, Long contaId) {
        validarTitular(emailTitular, contaId);
        LocalDateTime agora = LocalDateTime.now(clock);
        Optional<LimitePixConfiguracao> configuracao = configuracaoRepository.findById(contaId);
        if (configuracao.isEmpty()) {
            return padrao(contaId);
        }
        LimitePixConfiguracao atual = configuracao.get();
        return resposta(aplicarPendentes(atual, agora), contaId);
    }

    @Transactional
    public LimitePixResponse solicitar(
            String emailTitular,
            Long contaId,
            LimitePixRequest request) {
        validarTitular(emailTitular, contaId, true);
        if (request == null) {
            throw new BusinessException("Os limites PIX devem ser informados.");
        }

        BigDecimal diarioSolicitado = validarLimite(
                request.limiteDiario(), LIMITE_DIARIO_PADRAO, "diário");
        BigDecimal noturnoSolicitado = validarLimite(
                request.limiteNoturno(), LIMITE_NOTURNO_PADRAO, "noturno");
        LocalDateTime agora = LocalDateTime.now(clock);
        LimitePixConfiguracao configuracao = configuracaoRepository.findById(contaId)
                .orElseGet(() -> novaConfiguracao(contaId, agora));
        aplicarPendentes(configuracao, agora);
        agendarOuAplicarDiario(configuracao, diarioSolicitado, agora);
        agendarOuAplicarNoturno(configuracao, noturnoSolicitado, agora);
        configuracao.setAtualizadoEm(agora);
        return resposta(configuracaoRepository.save(configuracao), contaId);
    }

    @Transactional
    public LimitesAtivos obterLimitesAtivos(Long contaId, LocalDateTime instante) {
        if (contaId == null || contaId <= 0 || instante == null) {
            throw new BusinessException("Conta e instante são obrigatórios para consultar limites PIX.");
        }
        Optional<LimitePixConfiguracao> configuracao =
                configuracaoRepository.findById(contaId);
        if (configuracao.isEmpty()) {
            return new LimitesAtivos(LIMITE_DIARIO_PADRAO, LIMITE_NOTURNO_PADRAO);
        }
        LimitePixConfiguracao atual = aplicarPendentes(configuracao.get(), instante);
        return new LimitesAtivos(atual.getLimiteDiario(), atual.getLimiteNoturno());
    }

    public void validarTitular(String emailTitular, Long contaId) {
        validarTitular(emailTitular, contaId, false);
    }

    private void validarTitular(String emailTitular, Long contaId, boolean bloquearConta) {
        if (emailTitular == null || emailTitular.isBlank() || contaId == null || contaId <= 0) {
            throw new BusinessException("Titular e conta são obrigatórios.");
        }
        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(emailTitular.trim());
        if (titulares.size() != 1) {
            throw new BusinessException("Titular não encontrado ou cadastro inconsistente.");
        }
        Optional<Conta> contaEncontrada = bloquearConta
                ? contaRepository.findByIdForUpdate(contaId)
                : contaRepository.findById(contaId);
        Conta conta = contaEncontrada
                .orElseThrow(() -> new BusinessException("Conta não encontrada."));
        if (!Objects.equals(titulares.get(0).getId(), conta.getClienteId())) {
            throw new BusinessException("A conta não pertence ao titular autenticado.");
        }
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    private LimitePixResponse resposta(LimitePixConfiguracao configuracao, Long contaId) {
        return new LimitePixResponse(
                contaId,
                configuracao.getLimiteDiario(),
                configuracao.getLimiteNoturno(),
                configuracao.getLimiteDiarioPendente(),
                configuracao.getLimiteDiarioEfetivoEm(),
                configuracao.getLimiteNoturnoPendente(),
                configuracao.getLimiteNoturnoEfetivoEm());
    }

    private LimitePixResponse padrao(Long contaId) {
        return new LimitePixResponse(
                contaId,
                LIMITE_DIARIO_PADRAO,
                LIMITE_NOTURNO_PADRAO,
                null,
                null,
                null,
                null);
    }

    private LimitePixConfiguracao novaConfiguracao(Long contaId, LocalDateTime agora) {
        LimitePixConfiguracao configuracao = new LimitePixConfiguracao();
        configuracao.setContaId(contaId);
        configuracao.setLimiteDiario(LIMITE_DIARIO_PADRAO);
        configuracao.setLimiteNoturno(LIMITE_NOTURNO_PADRAO);
        configuracao.setAtualizadoEm(agora);
        return configuracao;
    }

    private LimitePixConfiguracao aplicarPendentes(
            LimitePixConfiguracao configuracao,
            LocalDateTime instante) {
        boolean alterado = false;
        if (configuracao.getLimiteDiarioPendente() != null
                && !instante.isBefore(configuracao.getLimiteDiarioEfetivoEm())) {
            configuracao.setLimiteDiario(configuracao.getLimiteDiarioPendente());
            configuracao.setLimiteDiarioPendente(null);
            configuracao.setLimiteDiarioEfetivoEm(null);
            alterado = true;
        }
        if (configuracao.getLimiteNoturnoPendente() != null
                && !instante.isBefore(configuracao.getLimiteNoturnoEfetivoEm())) {
            configuracao.setLimiteNoturno(configuracao.getLimiteNoturnoPendente());
            configuracao.setLimiteNoturnoPendente(null);
            configuracao.setLimiteNoturnoEfetivoEm(null);
            alterado = true;
        }
        if (alterado) {
            configuracao.setAtualizadoEm(instante);
            configuracaoRepository.save(configuracao);
        }
        return configuracao;
    }

    private void agendarOuAplicarDiario(
            LimitePixConfiguracao configuracao,
            BigDecimal solicitado,
            LocalDateTime agora) {
        if (solicitado.compareTo(configuracao.getLimiteDiario()) <= 0) {
            configuracao.setLimiteDiario(solicitado);
            configuracao.setLimiteDiarioPendente(null);
            configuracao.setLimiteDiarioEfetivoEm(null);
        } else if (configuracao.getLimiteDiarioPendente() == null
                || solicitado.compareTo(configuracao.getLimiteDiarioPendente()) != 0) {
            configuracao.setLimiteDiarioPendente(solicitado);
            configuracao.setLimiteDiarioEfetivoEm(agora.plusHours(PRAZO_AUMENTO_HORAS));
        }
    }

    private void agendarOuAplicarNoturno(
            LimitePixConfiguracao configuracao,
            BigDecimal solicitado,
            LocalDateTime agora) {
        if (solicitado.compareTo(configuracao.getLimiteNoturno()) <= 0) {
            configuracao.setLimiteNoturno(solicitado);
            configuracao.setLimiteNoturnoPendente(null);
            configuracao.setLimiteNoturnoEfetivoEm(null);
        } else if (configuracao.getLimiteNoturnoPendente() == null
                || solicitado.compareTo(configuracao.getLimiteNoturnoPendente()) != 0) {
            configuracao.setLimiteNoturnoPendente(solicitado);
            configuracao.setLimiteNoturnoEfetivoEm(agora.plusHours(PRAZO_AUMENTO_HORAS));
        }
    }

    private BigDecimal validarLimite(BigDecimal valor, BigDecimal maximo, String tipo) {
        if (valor == null || valor.signum() <= 0
                || valor.compareTo(maximo) > 0
                || valor.stripTrailingZeros().scale() > 2) {
            throw new BusinessException("O limite " + tipo
                    + " deve ser positivo, ter até duas casas decimais e não exceder o padrão.");
        }
        try {
            return valor.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException("O limite " + tipo + " deve ter no máximo duas casas decimais.");
        }
    }

    public record LimitesAtivos(BigDecimal diario, BigDecimal noturno) {
    }
}
