// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.pix.engine.PixEngine;
import br.com.ebc.pix.engine.PixKeyLookup;
import br.com.ebc.pix.engine.PixRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PixEngineTest {

    @Test
    void processaPixUsandoTitularResolvidoNoDict() {
        PixKeyLookup lookup = mock(PixKeyLookup.class);
        when(lookup.buscarTitularDaChave("chave@ebc.com")).thenReturn("dict-owner-31");
        PixEngine engine = new PixEngine(lookup);
        PixRequest request = new PixRequest();
        request.setChavePix("chave@ebc.com");
        request.setValor(new BigDecimal("25.00"));

        var resposta = engine.processarPix(request);

        assertEquals("ACK_SPI_" + resposta.getEndToEndId().substring(0, 8), resposta.getStatus());
    }

    @Test
    void rejeitaPixSemValorAntesDeConsultarDict() {
        PixEngine engine = new PixEngine(mock(PixKeyLookup.class));
        PixRequest request = new PixRequest();
        request.setChavePix("chave@ebc.com");

        assertThrows(IllegalArgumentException.class, () -> engine.processarPix(request));
    }
}
