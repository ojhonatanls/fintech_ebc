// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.bff;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class MobileFeedService {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final int TRANSACOES_NO_FEED = 10;
    private static final int DEVOLUCOES_NO_FEED = 20;
    private static final int DEVOLUCOES_POR_TRANSACAO = 20;
    private static final int DEVOLUCOES_POR_PAGINA = 10;

    private final RestClient coreClient;

    public MobileFeedService(
            RestClient.Builder restClientBuilder,
            @Value("${ebc.core.base-url}") String coreBaseUrl) {
        this.coreClient = restClientBuilder.baseUrl(coreBaseUrl).build();
    }

    public MobileFeedResponse carregarHomeFeed(String authorization) {
        String bearerToken = validarAuthorization(authorization);
        List<ContaApiResponse> contasApi = coreClient.get()
                .uri("/contas/minhas")
                .header("Authorization", bearerToken)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        if (contasApi == null) {
            throw new IllegalStateException("Core retornou uma lista de contas vazia");
        }

        List<MobileFeedResponse.ContaResumo> contas = new ArrayList<>();
        List<TransacaoFeedCandidate> transacoes = new ArrayList<>();
        BigDecimal saldoTotal = BigDecimal.ZERO.setScale(2);

        for (ContaApiResponse conta : contasApi) {
            validarConta(conta);
            BigDecimal saldo = BigDecimal.valueOf(conta.saldo()).setScale(2, RoundingMode.HALF_UP);
            contas.add(new MobileFeedResponse.ContaResumo(
                    conta.id(), conta.numero(), conta.agencia(), saldo, conta.status()));
            saldoTotal = saldoTotal.add(saldo);

            List<TransacaoApiResponse> transacoesConta = coreClient.get()
                    .uri("/extrato/{numero}", conta.numero())
                    .header("Authorization", bearerToken)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            if (transacoesConta == null) {
                throw new IllegalStateException("Core retornou extrato sem conteudo");
            }
            for (TransacaoApiResponse transacao : transacoesConta) {
                if (transacao == null
                        || transacao.id() == null
                        || transacao.valor() == null
                        || transacao.criadoEm() == null) {
                    continue;
                }
                transacoes.add(new TransacaoFeedCandidate(conta.id(), transacao));
            }
        }

        List<TransacaoFeedCandidate> maisRecentes = transacoes.stream()
                .sorted(Comparator.comparing(
                        (TransacaoFeedCandidate item) -> item.transacao().criadoEm())
                        .reversed())
                .limit(TRANSACOES_NO_FEED)
                .toList();
        List<MobileFeedResponse.TransacaoResumo> resumoTransacoes =
                maisRecentes.stream()
                        .map(item -> new MobileFeedResponse.TransacaoResumo(
                                item.transacao().id(),
                                item.contaId(),
                                item.transacao().valor(),
                                item.transacao().tipo(),
                                item.transacao().descricao(),
                                item.transacao().criadoEm()))
                        .toList();
        Map<String, MobileFeedResponse.PixDevolucaoResumo> devolucoesPorId =
                new LinkedHashMap<>();
        for (TransacaoFeedCandidate item : maisRecentes) {
            TransacaoApiResponse transacao = item.transacao();
            if (!"PIX".equals(transacao.tipo())
                    || !"CONCLUIDA".equals(transacao.status())
                    || !Objects.equals(transacao.contaDestinoId(), item.contaId())
                    || transacao.nossoNumero() == null
                    || transacao.nossoNumero().isBlank()) {
                continue;
            }
            for (CorePixDevolucao devolucao : carregarHistoricoDevolucoes(
                    bearerToken,
                    transacao.nossoNumero(),
                    transacao.id())) {
                MobileFeedResponse.PixDevolucaoResumo resumo =
                        new MobileFeedResponse.PixDevolucaoResumo(
                                devolucao.refundId(),
                                transacao.id(),
                                devolucao.transacaoDevolucaoId(),
                                devolucao.valor().setScale(2, RoundingMode.UNNECESSARY),
                                devolucao.status(),
                                devolucao.criadaEm());
                MobileFeedResponse.PixDevolucaoResumo existente =
                        devolucoesPorId.putIfAbsent(devolucao.refundId(), resumo);
                if (existente != null && !existente.equals(resumo)) {
                    throw new IllegalStateException(
                            "PIX_REC_204 refundId repetido com conteúdo divergente");
                }
            }
        }
        List<MobileFeedResponse.PixDevolucaoResumo> devolucoesRecentes =
                devolucoesPorId.values().stream()
                        .sorted(Comparator.comparing(
                                        MobileFeedResponse.PixDevolucaoResumo::criadaEm)
                                .reversed()
                                .thenComparing(
                                        MobileFeedResponse.PixDevolucaoResumo::refundId))
                        .limit(DEVOLUCOES_NO_FEED)
                        .toList();
        return new MobileFeedResponse(
                Instant.now(),
                saldoTotal,
                contas,
                resumoTransacoes,
                devolucoesRecentes);
    }

    private List<CorePixDevolucao> carregarHistoricoDevolucoes(
            String bearerToken,
            String originalEndToEndId,
            Long transacaoOriginalId) {
        Map<String, CorePixDevolucao> porRefundId = new LinkedHashMap<>();
        int pagina = 0;
        boolean consultarProxima = true;
        while (consultarProxima && pagina < DEVOLUCOES_POR_TRANSACAO
                / DEVOLUCOES_POR_PAGINA
                && porRefundId.size() < DEVOLUCOES_POR_TRANSACAO) {
            PixDevolucaoHistorico historico = coreClient.get()
                    .uri("/pix/devolucoes/{originalEndToEndId}?pagina={pagina}"
                                    + "&tamanhoPagina={tamanhoPagina}",
                            originalEndToEndId,
                            pagina,
                            DEVOLUCOES_POR_PAGINA)
                    .header("Authorization", bearerToken)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            if (historico == null) {
                throw new IllegalStateException(
                        "Core retornou histórico de devolução sem conteúdo");
            }
            if (!Objects.equals(historico.transacaoOriginalId(), transacaoOriginalId)
                    || transacaoOriginalId == null
                    || transacaoOriginalId <= 0) {
                throw new IllegalStateException(
                        "Core retornou a transação original da devolução inválida");
            }
            if (historico.originalEndToEndId() != null
                    && !originalEndToEndId.equals(historico.originalEndToEndId())) {
                throw new IllegalStateException(
                        "PIX_REC_212 histórico vinculado a outra transação");
            }
            validarResumoHistorico(historico);
            if (historico.pagina() != null && historico.pagina() != pagina) {
                throw new IllegalStateException("PIX_REC_205 página de devolução divergente");
            }
            if (historico.tamanhoPagina() != null
                    && historico.tamanhoPagina() != DEVOLUCOES_POR_PAGINA) {
                throw new IllegalStateException("PIX_REC_206 tamanho de página divergente");
            }
            if (historico.totalSolicitacoes() != null
                    && (historico.totalSolicitacoes() < 0
                    || historico.totalSolicitacoes() < historico.devolucoes().size())) {
                throw new IllegalStateException("PIX_REC_207 total de devoluções inválido");
            }
            if (historico.devolucoes().size() > DEVOLUCOES_POR_PAGINA) {
                throw new IllegalStateException("PIX_REC_208 página excedeu o limite");
            }
            if (historico.totalSolicitacoes() != null
                    && historico.totalSolicitacoes()
                    > (long) pagina * DEVOLUCOES_POR_PAGINA
                    && historico.devolucoes().isEmpty()) {
                throw new IllegalStateException(
                        "PIX_REC_213 página de devoluções incompleta");
            }
            for (CorePixDevolucao devolucao : historico.devolucoes()) {
                if (devolucao == null) {
                    continue;
                }
                validarDevolucao(devolucao);
                CorePixDevolucao existente =
                        porRefundId.putIfAbsent(devolucao.refundId(), devolucao);
                if (existente != null && !existente.equals(devolucao)) {
                    throw new IllegalStateException(
                            "PIX_REC_204 refundId repetido com conteúdo divergente");
                }
            }
            if (historico.devolucoes().isEmpty()) {
                consultarProxima = false;
            } else if (historico.totalSolicitacoes() != null) {
                consultarProxima = (long) (pagina + 1) * DEVOLUCOES_POR_PAGINA
                        < historico.totalSolicitacoes();
            } else {
                consultarProxima =
                        historico.devolucoes().size() == DEVOLUCOES_POR_PAGINA;
            }
            pagina++;
        }
        return List.copyOf(porRefundId.values());
    }

    private void validarResumoHistorico(PixDevolucaoHistorico historico) {
        validarValorHistorico(historico.valorOriginal(), false);
        validarValorHistorico(historico.valorDevolvido(), false);
        validarValorHistorico(historico.saldoDevolvivel(), true);
        if (historico.valorOriginal() != null
                && historico.valorOriginal().signum() <= 0) {
            throw new IllegalStateException(
                    "PIX_REC_211 valor original de devolução inválido");
        }
        if (historico.valorOriginal() == null
                || historico.valorDevolvido() == null
                || historico.saldoDevolvivel() == null) {
            return;
        }
        BigDecimal saldoCalculado =
                historico.valorOriginal().subtract(historico.valorDevolvido());
        if (saldoCalculado.compareTo(historico.saldoDevolvivel()) != 0
                || (historico.excedeValorOriginal() != null
                && historico.excedeValorOriginal() != (saldoCalculado.signum() < 0))) {
            throw new IllegalStateException(
                    "PIX_REC_209 resumo de devolução não conserva o valor original");
        }
    }

    private void validarValorHistorico(BigDecimal valor, boolean permiteNegativo) {
        if (valor != null
                && ((valor.signum() < 0 && !permiteNegativo)
                || valor.stripTrailingZeros().scale() > 2
                || valor.precision() > 18)) {
            throw new IllegalStateException(
                    "PIX_REC_210 total histórico fora da precisão monetária");
        }
    }

    private String validarAuthorization(String authorization) {
        if (authorization == null || !authorization.regionMatches(
                true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            throw new IllegalArgumentException("Token de acesso Bearer obrigatorio");
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();
        if (token.isBlank() || token.contains(" ")) {
            throw new IllegalArgumentException("Token de acesso Bearer invalido");
        }
        return BEARER_PREFIX + token;
    }

    private void validarConta(ContaApiResponse conta) {
        if (conta == null || conta.id() == null || conta.id() <= 0
                || conta.numero() == null || conta.numero().isBlank()
                || conta.agencia() == null || conta.saldo() == null) {
            throw new IllegalStateException("Core retornou dados de conta incompletos");
        }
    }

    private void validarDevolucao(CorePixDevolucao devolucao) {
        if (devolucao.refundId() == null
                || devolucao.refundId().isBlank()
                || devolucao.valor() == null
                || devolucao.valor().signum() <= 0
                || devolucao.valor().stripTrailingZeros().scale() > 2
                || devolucao.refundId().length() > 100
                || devolucao.status() == null
                || devolucao.status().isBlank()
                || devolucao.status().length() > 32
                || (devolucao.transacaoDevolucaoId() != null
                && devolucao.transacaoDevolucaoId() <= 0)
                || ("CONCLUIDA".equals(devolucao.status())
                && devolucao.transacaoDevolucaoId() == null)
                || ("PROCESSANDO".equals(devolucao.status())
                && devolucao.transacaoDevolucaoId() != null)
                || devolucao.criadaEm() == null) {
            throw new IllegalStateException(
                    "Core retornou um histórico de devolução inconsistente");
        }
    }

    private record ContaApiResponse(
            Long id,
            String agencia,
            String numero,
            Double saldo,
            String status) {
    }

    private record TransacaoApiResponse(
            Long id,
            Long contaOrigemId,
            Long contaDestinoId,
            BigDecimal valor,
            String tipo,
            String descricao,
            String status,
            String nossoNumero,
            java.time.LocalDateTime criadoEm) {
    }

    private record TransacaoFeedCandidate(
            Long contaId,
            TransacaoApiResponse transacao) {
    }

    private record PixDevolucaoHistorico(
            String originalEndToEndId,
            Long transacaoOriginalId,
            BigDecimal valorOriginal,
            BigDecimal valorDevolvido,
            BigDecimal saldoDevolvivel,
            Boolean excedeValorOriginal,
            Long totalSolicitacoes,
            Integer pagina,
            Integer tamanhoPagina,
            List<CorePixDevolucao> devolucoes) {
        private PixDevolucaoHistorico {
            devolucoes = devolucoes == null
                    ? List.of()
                    : java.util.Collections.unmodifiableList(new ArrayList<>(devolucoes));
        }
    }

    private record CorePixDevolucao(
            String refundId,
            BigDecimal valor,
            String status,
            java.time.LocalDateTime criadaEm,
            Long transacaoDevolucaoId,
            Boolean lancamentosConciliados) {
    }
}
