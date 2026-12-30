// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.infrastructure.email;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TransferenciaEmailTemplateTest {

    private final ResourceBundleMessageSource messageSource = messageSource();
    private final TransferenciaEmailTemplate template = new TransferenciaEmailTemplate(
            new DefaultResourceLoader(), messageSource);

    @Test
    void renderizaConfirmacaoComDadosDaTransferencia() {
        LocaleContextHolder.setLocale(Locale.forLanguageTag("pt-BR"));
        try {
            String html = template.renderizar("Mariana", "R$ 75,90", "000123-4");

            assertTrue(html.contains("Olá, Mariana."));
            assertTrue(html.contains("<title>Transferência concluída</title>"));
            assertTrue(html.contains("R$ 75,90"));
            assertTrue(html.contains("000123-4"));
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    @Test
    void codificaValoresInseridosNoHtml() {
        String html = template.renderizar("<script>alert(1)</script>", "R$ 1,00", "123");

        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assertTrue(!html.contains("<script>alert(1)</script>"));
    }

    @Test
    void selecionaTextoConformeLocaleDaSolicitacao() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        try {
            String html = template.renderizar("Alex", "$10.00", "123");

            assertTrue(html.contains("<title>Transfer completed</title>"));
            assertTrue(html.contains("Hello, Alex."));
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    private ResourceBundleMessageSource messageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }
}
