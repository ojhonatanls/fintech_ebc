// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.ui.sdui;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScreenRendererTest {

    private final ScreenRenderer renderer = new ScreenRenderer();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void escapaConteudoDinamicoDaTela() throws Exception {
        var config = objectMapper.readTree("{\"promoTitle\":\"Oferta <VIP> & 'EBC'\"}");

        assertEquals("<View><Text>Oferta &lt;VIP&gt; &amp; &apos;EBC&apos;</Text></View>",
                renderer.renderHomeScreen(config));
    }

    @Test
    void rejeitaConfiguracaoSemTituloTextual() throws Exception {
        var config = objectMapper.readTree("{\"promoTitle\":42}");

        assertThrows(IllegalArgumentException.class, () -> renderer.renderHomeScreen(config));
    }
}
