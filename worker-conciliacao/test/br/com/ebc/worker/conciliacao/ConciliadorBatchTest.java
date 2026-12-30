// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.worker.conciliacao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConciliadorBatchTest {

    private final ConciliadorBatch conciliador = new ConciliadorBatch();

    @TempDir
    Path diretorioTemporario;

    @Test
    void identificaLancamentosConciliadosAusentesDivergentesEDuplicados() {
        List<ConciliadorBatch.Lancamento> banco = List.of(
                lancamento("EBC-001", "10.00"),
                lancamento("EBC-001", "10.00"),
                lancamento("EBC-002", "25.00"),
                lancamento("EBC-003", "8.00"));
        List<ConciliadorBatch.Lancamento> ledger = List.of(
                lancamento("EBC-001", "10.00"),
                lancamento("EBC-002", "20.00"),
                lancamento("EBC-004", "12.00"));

        ConciliadorBatch.ResultadoConciliacao resultado = conciliador.reconciliar(banco, ledger);

        assertEquals(4, resultado.totalArquivoBanco());
        assertEquals(3, resultado.totalLedger());
        assertEquals(1, resultado.totalConciliadas());
        assertEquals(4, resultado.divergencias().size());
        assertEquals(ConciliadorBatch.TipoDivergencia.DUPLICADO_NO_ARQUIVO_BANCARIO,
                resultado.divergencias().get(0).tipo());
    }

    @Test
    void rejeitaValoresForaDaPrecisaoDeCentavos() {
        assertThrows(IllegalArgumentException.class,
                () -> conciliador.reconciliar(
                        List.of(lancamento("EBC-001", "10.001")),
                        List.of()));
    }

    @Test
    void processaArquivosCsvDoBancoEDoLedger() throws IOException {
        Path arquivoBanco = diretorioTemporario.resolve("banco.csv");
        Path arquivoLedger = diretorioTemporario.resolve("ledger.csv");
        Files.writeString(arquivoBanco, "endToEndId;valor\nEBC-001;10.00\n");
        Files.writeString(arquivoLedger, "endToEndId;valor\nEBC-001;10.0\n");

        ConciliadorBatch.ResultadoConciliacao resultado =
                conciliador.processDailyFiles(arquivoBanco, arquivoLedger);

        assertEquals(1, resultado.totalArquivoBanco());
        assertEquals(1, resultado.totalLedger());
        assertEquals(1, resultado.totalConciliadas());
        assertEquals(0, resultado.divergencias().size());
    }

    private ConciliadorBatch.Lancamento lancamento(String id, String valor) {
        return new ConciliadorBatch.Lancamento(id, new BigDecimal(valor));
    }
}
