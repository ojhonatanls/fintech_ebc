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
import java.util.List;
import java.util.Objects;

@Service
public class MobileFeedService {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final int TRANSACOES_NO_FEED = 10;
    private static final int DEVOLUCOES_NO_FEED = 20;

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
        List<MobileFeedResponse.PixDevolucaoResumo> devolucoes = new ArrayList<>();
        for (TransacaoFeedCandidate item : maisRecentes) {
            TransacaoApiResponse transacao = item.transacao();
            if (!"PIX".equals(transacao.tipo())
                    || !"CONCLUIDA".equals(transacao.status())
                    || !Objects.equals(transacao.contaDestinoId(), item.contaId())
                    || transacao.nossoNumero() == null
                    || transacao.nossoNumero().isBlank()) {
                continue;
            }
            PixDevolucaoHistorico historico = coreClient.get()
                    .uri("/pix/devolucoes/{originalEndToEndId}?pagina=0&tamanhoPagina=10",
                            transacao.nossoNumero())
                    .header("Authorization", bearerToken)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            if (historico == null) {
                throw new IllegalStateException(
                        "Core retornou histórico de devolução sem conteúdo");
            }
            if (historico.transacaoOriginalId() == null
                    || historico.transacaoOriginalId() <= 0) {
                throw new IllegalStateException(
                        "Core retornou a transação original da devolução inválida");
            }
            if (historico.devolucoes() == null) {
                continue;
            }
            for (CorePixDevolucao devolucao : historico.devolucoes()) {
                if (devolucao == null) {
                    continue;
                }
                validarDevolucao(devolucao);
                devolucoes.add(new MobileFeedResponse.PixDevolucaoResumo(
                        devolucao.refundId(),
                        historico.transacaoOriginalId(),
                        devolucao.transacaoDevolucaoId(),
                        devolucao.valor().setScale(2, RoundingMode.UNNECESSARY),
                        devolucao.status(),
                        devolucao.criadaEm()));
            }
        }
        List<MobileFeedResponse.PixDevolucaoResumo> devolucoesRecentes =
                devolucoes.stream()
                        .sorted(Comparator.comparing(
                                MobileFeedResponse.PixDevolucaoResumo::criadaEm).reversed())
                        .limit(DEVOLUCOES_NO_FEED)
                        .toList();
        return new MobileFeedResponse(
                Instant.now(),
                saldoTotal,
                contas,
                resumoTransacoes,
                devolucoesRecentes);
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
                || devolucao.status() == null
                || devolucao.status().isBlank()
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
            boolean excedeValorOriginal,
            long totalSolicitacoes,
            int pagina,
            int tamanhoPagina,
            List<CorePixDevolucao> devolucoes) {
    }

    private record CorePixDevolucao(
            String refundId,
            BigDecimal valor,
            String motivo,
            String status,
            java.time.LocalDateTime criadaEm,
            Long transacaoDevolucaoId,
            Boolean lancamentosConciliados) {
    }
}
