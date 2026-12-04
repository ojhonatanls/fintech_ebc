package br.com.ebc.ui.sdui;

import com.fasterxml.jackson.databind.JsonNode;

public class ScreenRenderer {

    private static final int MAX_TITULO_TAMANHO = 120;

    public String renderHomeScreen(JsonNode serverConfig) {
        if (serverConfig == null || !serverConfig.isObject()) {
            throw new IllegalArgumentException("Configuracao da tela inicial invalida");
        }

        JsonNode titulo = serverConfig.get("promoTitle");
        if (titulo == null || !titulo.isTextual() || titulo.asText().isBlank()) {
            throw new IllegalArgumentException("Titulo promocional obrigatorio");
        }
        if (titulo.asText().length() > MAX_TITULO_TAMANHO) {
            throw new IllegalArgumentException("Titulo promocional excede o tamanho permitido");
        }

        return "<View><Text>" + escaparXml(titulo.asText().trim()) + "</Text></View>";
    }

    private String escaparXml(String texto) {
        return texto.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
