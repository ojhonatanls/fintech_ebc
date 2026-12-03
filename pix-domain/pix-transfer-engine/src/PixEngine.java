package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Motor de Orquestração do PIX.
 * Responsável por validar chaves, comunicar-se com o DICT do Banco Central
 * e gerenciar o fluxo SPI (Sistema de Pagamentos Instantâneos).
 */
public class PixEngine {

    private static final BigDecimal LIMITE_NOTURNO = new BigDecimal("1000.00");
    private static final LocalDateTime INICIO_HORARIO_NOTURNO = LocalDateTime.of(0, 0, 0, 0, 0);
    private static final LocalDateTime FIM_HORARIO_NOTURNO = LocalDateTime.of(0, 0, 0, 6, 0);

    public PixResponse processarPix(PixRequest request) {
        validateRequest(request);
        
        String endToEndId = UUID.randomUUID().toString();
        
        // 1. Validação de Chave no DICT (Simulado)
        String ownerId = validateKeyInDict(request.getChavePix());
        
        // 2. Verificação de Horário e Limites
        checkNightTimeLimits(request.getValor());

        // 3. Comunicação com SPI
        String spiStatus = sendToSPI(endToEndId, request.getValor(), ownerId);

        return new PixResponse(endToEndId, spiStatus, LocalDateTime.now());
    }

    private void validateRequest(PixRequest request) {
        if (request.getValor().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Valor do PIX deve ser positivo");
        }
        if (request.getChavePix() == null || request.getChavePix().isEmpty()) {
            throw new IllegalArgumentException("Chave PIX é obrigatória");
        }
    }

    private String validateKeyInDict(String chave) {
        // Simula latência de rede com o Banco Central
        try { Thread.sleep(50); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return "OWNER_" + chave.hashCode();
    }

    private void checkNightTimeLimits(BigDecimal valor) {
        LocalDateTime now = LocalDateTime.now();
        if (now.isAfter(INICIO_HORARIO_NOTURNO) && now.isBefore(FIM_HORARIO_NOTURNO)) {
            if (valor.compareTo(LIMITE_NOTURNO) > 0) {
                throw new SecurityException("Valor excede o limite noturno do PIX de R$ 1.000,00");
            }
        }
    }

    private String sendToSPI(String endToEndId, BigDecimal valor, String ownerId) {
        // Lógica complexa de criptografia e envio ISO 20022
        return "ACK_SPI_" + endToEndId.substring(0, 8);
    }
}

class PixRequest {
    private String chavePix;
    private BigDecimal valor;
    // Getters e Setters omitidos para brevidade
    public String getChavePix() { return chavePix; }
    public void setChavePix(String chavePix) { this.chavePix = chavePix; }
    public BigDecimal getValor() { return valor; }
    public void setValor(BigDecimal valor) { this.valor = valor; }
}

class PixResponse {
    private String endToEndId;
    private String status;
    private LocalDateTime processedAt;
    
    public PixResponse(String endToEndId, String status, LocalDateTime processedAt) {
        this.endToEndId = endToEndId;
        this.status = status;
        this.processedAt = processedAt;
    }
    // Getters omitidos
    public String getEndToEndId() { return endToEndId; }
    public String getStatus() { return status; }
    public LocalDateTime getProcessedAt() { return processedAt; }
}
