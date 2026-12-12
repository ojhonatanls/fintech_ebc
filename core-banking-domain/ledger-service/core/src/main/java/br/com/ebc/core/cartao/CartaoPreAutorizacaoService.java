package br.com.ebc.core.cartao;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CartaoPreAutorizacaoService {
    private final CartaoRepository cartaoRepository;
    private final CartaoPreAutorizacaoRepository retencaoRepository;
    private final CartaoPreAutorizacaoCapturaRepository capturaRepository;
    private final TransacaoRepository transacaoRepository;
    private final LancamentoContabilService lancamentoContabilService;
    private final OutboxEventService outboxEventService;

    public CartaoPreAutorizacaoService(
            CartaoRepository cartaoRepository,
            CartaoPreAutorizacaoRepository retencaoRepository,
            CartaoPreAutorizacaoCapturaRepository capturaRepository,
            TransacaoRepository transacaoRepository,
            LancamentoContabilService lancamentoContabilService,
            OutboxEventService outboxEventService) {
        this.cartaoRepository = cartaoRepository;
        this.retencaoRepository = retencaoRepository;
        this.capturaRepository = capturaRepository;
        this.transacaoRepository = transacaoRepository;
        this.lancamentoContabilService = lancamentoContabilService;
        this.outboxEventService = outboxEventService;
    }

    @Transactional
    public CartaoPreAutorizacaoResponse autorizar(
            Long cartaoId, CartaoPreAutorizacaoRequest request) {
        validarAutorizacao(request);
        Cartao cartao = cartaoRepository.findById(cartaoId)
                .orElseThrow(() -> new BusinessException("Cartao nao encontrado"));
        if (!"ATIVO".equals(cartao.getStatus()) || !"CREDITO".equals(cartao.getTipo())) {
            throw new BusinessException("Cartao nao disponivel para pre-autorizacao");
        }
        if (cartao.getLimite() == null || cartao.getSaldoDevedor() == null) {
            throw new BusinessException("Limite do cartao indisponivel");
        }
        BigDecimal valor = dinheiro(request.valor());
        BigDecimal disponivel = cartao.getLimite().subtract(cartao.getSaldoDevedor());
        if (disponivel.compareTo(valor) < 0) {
            throw new BusinessException("Limite insuficiente. Disponivel: " + disponivel);
        }

        LocalDateTime agora = LocalDateTime.now();
        UUID retencaoId = request.chaveIdempotencia();
        if (retencaoId == null) {
            retencaoId = UUID.randomUUID();
        }
        OptionalRetencao existente = encontrarPorRetencao(retencaoId);
        if (existente.retencao() != null) {
            if (existente.retencao().getCartaoId().equals(cartaoId)
                    && existente.retencao().getValorAutorizado().compareTo(valor) == 0) {
                return resposta(existente.retencao());
            }
            throw new BusinessException("Chave de idempotencia ja utilizada em outra retencao");
        }
        if (retencaoRepository.findByChaveRede(request.chaveRede()).isPresent()) {
            throw new BusinessException("Chave da rede ja utilizada");
        }

        CartaoPreAutorizacao retencao = new CartaoPreAutorizacao();
        retencao.setRetencaoId(retencaoId);
        retencao.setCartaoId(cartaoId);
        retencao.setChaveRede(request.chaveRede().trim());
        retencao.setValorAutorizado(valor);
        retencao.setValorCapturado(BigDecimal.ZERO.setScale(2));
        retencao.setStatus(CartaoPreAutorizacao.ABERTA);
        retencao.setExpiraEm(agora.plusMinutes(request.validadeMinutos()));
        retencao.setCriadoEm(agora);
        retencao.setAtualizadoEm(agora);
        retencao.setVersao(1);

        cartao.setSaldoDevedor(cartao.getSaldoDevedor().add(valor).setScale(
                2, RoundingMode.UNNECESSARY));
        cartaoRepository.save(cartao);
        return resposta(retencaoRepository.save(retencao));
    }

    @Transactional
    public CartaoPreAutorizacaoCaptura capturar(
            UUID retencaoId, CartaoCapturaRequest request) {
        if (request == null || request.capturaId() == null || request.valor() == null) {
            throw new BusinessException("Captura e chave de idempotencia sao obrigatorias");
        }
        BigDecimal valor = dinheiro(request.valor());
        if (valor.signum() <= 0) {
            throw new BusinessException("Valor da captura deve ser positivo");
        }

        var capturaAnterior = capturaRepository.findByCapturaId(request.capturaId());
        if (capturaAnterior.isPresent()) {
            CartaoPreAutorizacaoCaptura captura = capturaAnterior.get();
            if (!captura.getRetencaoId().equals(
                    retencaoRepository.findByRetencaoIdForUpdate(retencaoId).orElseThrow(
                            () -> new BusinessException("Retencao nao encontrada")).getId())
                    || captura.getValor().compareTo(valor) != 0) {
                throw new BusinessException("Chave de captura ja utilizada em outra operacao");
            }
            return captura;
        }

        CartaoPreAutorizacao retencao = retencaoRepository.findByRetencaoIdForUpdate(retencaoId)
                .orElseThrow(() -> new BusinessException("Retencao nao encontrada"));
        LocalDateTime agora = LocalDateTime.now();
        if (!CartaoPreAutorizacao.ABERTA.equals(retencao.getStatus())
                && !CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA.equals(retencao.getStatus())) {
            throw new BusinessException("Retencao nao esta ativa");
        }
        if (!retencao.getExpiraEm().isAfter(agora)) {
            throw new BusinessException("Retencao expirou");
        }
        if (valor.compareTo(retencao.restante()) > 0) {
            throw new BusinessException("Captura excede o saldo autorizado");
        }

        Cartao cartao = cartaoRepository.findById(retencao.getCartaoId())
                .orElseThrow(() -> new BusinessException("Cartao nao encontrado"));
        BigDecimal capturado = retencao.getValorCapturado().add(valor)
                .setScale(2, RoundingMode.UNNECESSARY);
        retencao.setValorCapturado(capturado);
        retencao.setStatus(capturado.compareTo(retencao.getValorAutorizado()) == 0
                ? CartaoPreAutorizacao.CAPTURADA
                : CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA);
        retencao.setAtualizadoEm(agora);
        retencao.setVersao(retencao.getVersao() + 1);
        CartaoPreAutorizacao salva = retencaoRepository.save(retencao);

        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(cartao.getContaId());
        transacao.setCartaoId(cartao.getId());
        transacao.setChaveIdempotencia(request.capturaId());
        transacao.setValor(valor);
        transacao.setTipo("COMPRA_CARTAO_CREDITO");
        transacao.setStatus("CONCLUIDA");
        transacao.setDescricao("Captura da pre-autorizacao " + retencao.getRetencaoId());
        transacao.setCriadoEm(agora);
        transacao.setNossoNumero(request.capturaId().toString());
        Transacao salvaTransacao = transacaoRepository.save(transacao);

        CartaoPreAutorizacaoCaptura captura = new CartaoPreAutorizacaoCaptura();
        captura.setRetencaoId(salva.getId());
        captura.setCapturaId(request.capturaId());
        captura.setValor(valor);
        captura.setTransacaoId(salvaTransacao.getId());
        captura.setCapturadaEm(agora);
        CartaoPreAutorizacaoCaptura salvaCaptura = capturaRepository.save(captura);
        lancamentoContabilService.registrarOperacaoContabil(
                salvaTransacao, valor, "CARTAO_A_RECEBER", "EMISSORES_CARTAO_A_PAGAR");
        outboxEventService.enfileirarTransacao("COMPRA_CARTAO_CAPTURADA", salvaTransacao);
        return salvaCaptura;
    }

    @Transactional
    public CartaoPreAutorizacaoResponse cancelar(
            UUID retencaoId, CartaoCancelarRetencaoRequest request) {
        if (request == null || request.motivo() == null || request.motivo().isBlank()) {
            throw new BusinessException("Motivo do cancelamento e obrigatorio");
        }
        CartaoPreAutorizacao retencao = retencaoRepository.findByRetencaoIdForUpdate(retencaoId)
                .orElseThrow(() -> new BusinessException("Retencao nao encontrada"));
        if (CartaoPreAutorizacao.CANCELADA.equals(retencao.getStatus())) {
            return resposta(retencao);
        }
        if (CartaoPreAutorizacao.CAPTURADA.equals(retencao.getStatus())
                || retencao.getValorCapturado().signum() > 0) {
            throw new BusinessException("Retencao com captura nao pode ser cancelada");
        }
        Cartao cartao = cartaoRepository.findById(retencao.getCartaoId())
                .orElseThrow(() -> new BusinessException("Cartao nao encontrado"));
        cartao.setSaldoDevedor(cartao.getSaldoDevedor()
                .subtract(retencao.restante()).setScale(2, RoundingMode.UNNECESSARY));
        cartaoRepository.save(cartao);
        retencao.setStatus(CartaoPreAutorizacao.CANCELADA);
        retencao.setAtualizadoEm(LocalDateTime.now());
        retencao.setVersao(retencao.getVersao() + 1);
        return resposta(retencaoRepository.save(retencao));
    }

    private OptionalRetencao encontrarPorRetencao(UUID retencaoId) {
        return new OptionalRetencao(retencaoRepository.findByRetencaoId(retencaoId).orElse(null));
    }

    private CartaoPreAutorizacaoResponse resposta(CartaoPreAutorizacao retencao) {
        return new CartaoPreAutorizacaoResponse(
                retencao.getRetencaoId(),
                retencao.getCartaoId(),
                retencao.getChaveRede(),
                retencao.getValorAutorizado(),
                retencao.getValorCapturado(),
                retencao.restante(),
                retencao.getStatus(),
                retencao.getExpiraEm(),
                retencao.getVersao());
    }

    private void validarAutorizacao(CartaoPreAutorizacaoRequest request) {
        if (request == null || request.valor() == null
                || request.chaveRede() == null || request.chaveRede().isBlank()
                || request.descricao() == null || request.descricao().isBlank()
                || request.validadeMinutos() < 1 || request.validadeMinutos() > 1440) {
            throw new BusinessException("Dados da pre-autorizacao invalidos");
        }
    }

    private BigDecimal dinheiro(BigDecimal valor) {
        if (valor.signum() <= 0) {
            throw new BusinessException("Valor da pre-autorizacao deve ser positivo");
        }
        try {
            return valor.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new BusinessException("Valor deve ter no maximo duas casas decimais");
        }
    }

    private record OptionalRetencao(CartaoPreAutorizacao retencao) {
    }
}
