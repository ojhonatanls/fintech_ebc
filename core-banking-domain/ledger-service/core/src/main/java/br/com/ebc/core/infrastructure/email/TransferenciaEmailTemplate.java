// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.infrastructure.email;

import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

@Component
public class TransferenciaEmailTemplate {

    private static final String TEMPLATE_PATH = "classpath:templates/transferencia-concluida.html";
    private final ResourceLoader resourceLoader;
    private final MessageSource messageSource;

    public TransferenciaEmailTemplate(ResourceLoader resourceLoader, MessageSource messageSource) {
        this.resourceLoader = resourceLoader;
        this.messageSource = messageSource;
    }

    public String renderizar(String nomeTitular, String valorFormatado, String contaDestino) {
        Objects.requireNonNull(nomeTitular, "O nome do titular deve ser informado.");
        Objects.requireNonNull(valorFormatado, "O valor formatado deve ser informado.");
        Objects.requireNonNull(contaDestino, "A conta de destino deve ser informada.");

        Resource template = resourceLoader.getResource(TEMPLATE_PATH);
        try (InputStream conteudo = template.getInputStream()) {
            String html = new String(conteudo.readAllBytes(), StandardCharsets.UTF_8);
            return html
                    .replace("{{titulo}}", texto("email.transferencia.titulo"))
                    .replace("{{saudacao}}", texto("email.transferencia.saudacao"))
                    .replace("{{confirmacao}}", texto("email.transferencia.confirmacao"))
                    .replace("{{rotuloConta}}", texto("email.transferencia.conta"))
                    .replace("{{avisoSeguranca}}", texto("email.transferencia.aviso"))
                    .replace("{{nomeTitular}}", HtmlUtils.htmlEscape(nomeTitular))
                    .replace("{{valorFormatado}}", HtmlUtils.htmlEscape(valorFormatado))
                    .replace("{{contaDestino}}", HtmlUtils.htmlEscape(contaDestino));
        } catch (IOException e) {
            throw new IllegalStateException("Não foi possível carregar o template de transferência.", e);
        }
    }

    private String texto(String codigo) {
        return messageSource.getMessage(codigo, null, LocaleContextHolder.getLocale());
    }
}
