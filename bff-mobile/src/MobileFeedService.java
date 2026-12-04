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
        List<MobileFeedResponse.TransacaoResumo> transacoes = new ArrayList<>();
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
            transacoesConta.stream()
                    .filter(Objects::nonNull)
                    .filter(transacao -> transacao.id() != null
                            && transacao.valor() != null
                            && transacao.criadoEm() != null)
                    .map(transacao -> new MobileFeedResponse.TransacaoResumo(
                            transacao.id(),
                            conta.id(),
                            transacao.valor(),
                            transacao.tipo(),
                            transacao.descricao(),
                            transacao.criadoEm()))
                    .forEach(transacoes::add);
        }

        List<MobileFeedResponse.TransacaoResumo> maisRecentes = transacoes.stream()
                .sorted(Comparator.comparing(
                        MobileFeedResponse.TransacaoResumo::criadaEm).reversed())
                .limit(TRANSACOES_NO_FEED)
                .toList();
        return new MobileFeedResponse(Instant.now(), saldoTotal, contas, maisRecentes);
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

    private record ContaApiResponse(
            Long id,
            String agencia,
            String numero,
            Double saldo,
            String status) {
    }

    private record TransacaoApiResponse(
            Long id,
            BigDecimal valor,
            String tipo,
            String descricao,
            java.time.LocalDateTime criadoEm) {
    }
}
