// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.worker.conciliacao;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ConciliadorBatch {

    private static final String CABECALHO_CSV = "endToEndId;valor";
    private static final System.Logger LOGGER = System.getLogger(ConciliadorBatch.class.getName());

    public static void main(String[] args) throws IOException {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException(
                    "Uso: ConciliadorBatch <arquivo-banco.csv> <arquivo-ledger.csv> [divergencias.csv]");
        }

        ConciliadorBatch conciliador = new ConciliadorBatch();
        ResultadoConciliacao resultado = conciliador.processDailyFiles(
                Path.of(args[0]), Path.of(args[1]));
        LOGGER.log(System.Logger.Level.INFO,
                "Conciliacao concluida: {0} lancamentos conferidos, {1} conciliados e {2} divergencias",
                resultado.totalArquivoBanco(), resultado.totalConciliadas(), resultado.divergencias().size());

        if (!resultado.divergencias().isEmpty()) {
            if (args.length < 3) {
                throw new IllegalStateException(
                        "Informe o caminho do relatorio para persistir as divergencias encontradas");
            }
            conciliador.gravarRelatorio(Path.of(args[2]), resultado.divergencias());
            System.exit(2);
        }
    }

    public ResultadoConciliacao processDailyFiles(Path arquivoBanco, Path arquivoLedger) throws IOException {
        return reconciliar(lerLancamentos(arquivoBanco), lerLancamentos(arquivoLedger));
    }

    public ResultadoConciliacao reconciliar(
            List<Lancamento> arquivoBanco,
            List<Lancamento> arquivoLedger) {
        if (arquivoBanco == null || arquivoLedger == null) {
            throw new IllegalArgumentException("Os dois arquivos da conciliacao sao obrigatorios");
        }

        Map<String, ArrayDeque<Lancamento>> ledgerPorEndToEnd = new HashMap<>();
        for (Lancamento lancamento : arquivoLedger) {
            validarLancamento(lancamento);
            ledgerPorEndToEnd.computeIfAbsent(lancamento.endToEndId(), chave -> new ArrayDeque<>())
                    .addLast(lancamento);
        }

        Set<String> endToEndVistosNoBanco = new HashSet<>();
        List<Divergencia> divergencias = new ArrayList<>();
        int conciliadas = 0;

        for (Lancamento lancamentoBanco : arquivoBanco) {
            validarLancamento(lancamentoBanco);
            if (!endToEndVistosNoBanco.add(lancamentoBanco.endToEndId())) {
                divergencias.add(new Divergencia(
                        lancamentoBanco.endToEndId(),
                        TipoDivergencia.DUPLICADO_NO_ARQUIVO_BANCARIO,
                        lancamentoBanco.valor(),
                        null));
                continue;
            }

            ArrayDeque<Lancamento> ocorrenciasLedger =
                    ledgerPorEndToEnd.get(lancamentoBanco.endToEndId());
            if (ocorrenciasLedger == null || ocorrenciasLedger.isEmpty()) {
                divergencias.add(new Divergencia(
                        lancamentoBanco.endToEndId(),
                        TipoDivergencia.AUSENTE_NO_LEDGER,
                        lancamentoBanco.valor(),
                        null));
                continue;
            }

            Lancamento lancamentoLedger = ocorrenciasLedger.removeFirst();
            if (lancamentoBanco.valor().compareTo(lancamentoLedger.valor()) != 0) {
                divergencias.add(new Divergencia(
                        lancamentoBanco.endToEndId(),
                        TipoDivergencia.VALOR_DIVERGENTE,
                        lancamentoBanco.valor(),
                        lancamentoLedger.valor()));
                continue;
            }
            conciliadas++;
        }

        ledgerPorEndToEnd.forEach((endToEndId, ocorrencias) -> {
            while (!ocorrencias.isEmpty()) {
                Lancamento naoEncontrado = ocorrencias.removeFirst();
                divergencias.add(new Divergencia(
                        endToEndId,
                        TipoDivergencia.AUSENTE_NO_ARQUIVO_BANCARIO,
                        null,
                        naoEncontrado.valor()));
            }
        });

        return new ResultadoConciliacao(
                arquivoBanco.size(), arquivoLedger.size(), conciliadas, divergencias);
    }

    private List<Lancamento> lerLancamentos(Path arquivo) throws IOException {
        if (arquivo == null || !Files.isRegularFile(arquivo) || !Files.isReadable(arquivo)) {
            throw new IllegalArgumentException("Arquivo de conciliacao inexistente ou sem permissao de leitura");
        }

        List<Lancamento> lancamentos = new ArrayList<>();
        try (BufferedReader leitor = Files.newBufferedReader(arquivo, StandardCharsets.UTF_8)) {
            String linha;
            int numeroLinha = 0;
            while ((linha = leitor.readLine()) != null) {
                numeroLinha++;
                if (linha.isBlank() || (numeroLinha == 1 && CABECALHO_CSV.equalsIgnoreCase(linha.trim()))) {
                    continue;
                }
                String[] campos = linha.split(";", -1);
                if (campos.length != 2) {
                    throw new IllegalArgumentException(
                            "Formato invalido no arquivo de conciliacao na linha " + numeroLinha);
                }
                try {
                    lancamentos.add(new Lancamento(
                            campos[0].trim(),
                            new BigDecimal(campos[1].trim())));
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException(
                            "Valor monetario invalido no arquivo de conciliacao na linha " + numeroLinha,
                            exception);
                }
            }
        }
        return lancamentos;
    }

    private void gravarRelatorio(Path destino, List<Divergencia> divergencias) throws IOException {
        if (destino == null || destino.getFileName() == null) {
            throw new IllegalArgumentException("Caminho do relatorio de divergencias invalido");
        }

        try (var escritor = Files.newBufferedWriter(destino, StandardCharsets.UTF_8)) {
            escritor.write("endToEndId;tipo;valorBanco;valorLedger");
            escritor.newLine();
            for (Divergencia divergencia : divergencias) {
                escritor.write(String.join(";",
                        divergencia.endToEndId(),
                        divergencia.tipo().name(),
                        formatarValor(divergencia.valorBanco()),
                        formatarValor(divergencia.valorLedger())));
                escritor.newLine();
            }
        }
    }

    private String formatarValor(BigDecimal valor) {
        return valor == null ? "" : valor.toPlainString();
    }

    private void validarLancamento(Lancamento lancamento) {
        if (lancamento == null || lancamento.endToEndId() == null
                || lancamento.endToEndId().isBlank()
                || lancamento.valor() == null
                || lancamento.valor().signum() <= 0
                || lancamento.valor().stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Lancamento financeiro invalido para conciliacao");
        }
    }

    public record Lancamento(String endToEndId, BigDecimal valor) {
    }

    public record Divergencia(
            String endToEndId,
            TipoDivergencia tipo,
            BigDecimal valorBanco,
            BigDecimal valorLedger) {
    }

    public record ResultadoConciliacao(
            int totalArquivoBanco,
            int totalLedger,
            int totalConciliadas,
            List<Divergencia> divergencias) {
        public ResultadoConciliacao {
            divergencias = List.copyOf(divergencias);
        }
    }

    public enum TipoDivergencia {
        AUSENTE_NO_LEDGER,
        AUSENTE_NO_ARQUIVO_BANCARIO,
        VALOR_DIVERGENTE,
        DUPLICADO_NO_ARQUIVO_BANCARIO
    }
}
