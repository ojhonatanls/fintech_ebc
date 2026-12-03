package br.com.ebc.ui.sdui;

import com.fasterxml.jackson.databind.JsonNode;

public class ScreenRenderer {
    
    public String renderHomeScreen(JsonNode serverConfig) {
        return "<View><Text>" + serverConfig.get("promoTitle").asText() + "</Text></View>";
    }
}
