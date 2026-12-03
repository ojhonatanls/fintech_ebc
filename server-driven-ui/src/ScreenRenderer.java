package br.com.ebc.ui.sdui;

import com.fasterxml.jackson.databind.JsonNode;

public class ScreenRenderer {
    
    public String renderHomeScreen(JsonNode serverConfig) {
        // Renderiza a tela inicial do app baseada no JSON recebido do servidor
        // Permite mudar layout de promoções sem atualizar o app na loja
        return "<View><Text>" + serverConfig.get("promoTitle").asText() + "</Text></View>";
    }
}
