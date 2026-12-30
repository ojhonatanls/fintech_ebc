// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import br.com.ebc.pix.spi.SpiConnector;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PixEngineTest {

    @Test
    void aplicaLimiteNoturnoNoInicioDaFaixaRegulatoria() {
        PixKeyLookup lookup = mock(PixKeyLookup.class);
        Clock horarioNoturno = Clock.fixed(
                Instant.parse("2026-12-03T02:00:00Z"), ZoneOffset.UTC);
        PixEngine engine = new PixEngine(lookup, new SpiConnector(), horarioNoturno);

        assertThrows(SecurityException.class,
                () -> engine.processarPix(pix("1000.01")));
        verifyNoInteractions(lookup);
    }

    @Test
    void permiteValorAcimaDoLimiteNoturnoDuranteODia() {
        PixKeyLookup lookup = mock(PixKeyLookup.class);
        when(lookup.buscarTitularDaChave("destino@ebc.com")).thenReturn("dict-owner-31");
        Clock horarioDiurno = Clock.fixed(
                Instant.parse("2026-12-03T18:00:00Z"), ZoneOffset.UTC);
        PixEngine engine = new PixEngine(lookup, new SpiConnector(), horarioDiurno);

        engine.processarPix(pix("1000.01"));
    }

    private PixRequest pix(String valor) {
        PixRequest request = new PixRequest();
        request.setChavePix("destino@ebc.com");
        request.setValor(new BigDecimal(valor));
        return request;
    }
}
