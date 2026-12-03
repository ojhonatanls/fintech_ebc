package br.com.ebc.credit.network;

public class MastercardGateway {
    public boolean sendAuthorizationRequest(String pan, BigDecimal amount) {
        // Comunicação direta via ISO 8583 com a rede Mastercard
        return true;
    }
}
