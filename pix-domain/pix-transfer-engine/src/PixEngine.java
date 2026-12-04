package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Motor de Orquestração do PIX.
 * Responsável por validar chaves, comunicar-se com o DICT do Banco Central
 * e gerenciar o fluxo SPI (Sistema de Pagamentos Instantâneos).
 */
@Service
public class PixEngine {

    private static final BigDecimal LIMITE_NOTURNO = new BigDecimal("1000.00");
    private static final LocalTime FIM_HORARIO_NOTURNO = LocalTime.of(6, 0);
    private static final ZoneId FUSO_PIX = ZoneId.of("America/Sao_Paulo");

    private final PixKeyLookup pixKeyLookup;

    public PixEngine(PixKeyLookup pixKeyLookup) {
        this.pixKeyLookup = pixKeyLookup;
    }

    public PixResponse processarPix(PixRequest request) {
        validateRequest(request);
        
        String endToEndId = UUID.randomUUID().toString();
        
        String ownerId = pixKeyLookup.buscarTitularDaChave(request.getChavePix());
        
        // 2. Verificação de Horário e Limites
        checkNightTimeLimits(request.getValor());

        // 3. Comunicação com SPI
        String spiStatus = sendToSPI(endToEndId, request.getValor(), ownerId);

        return new PixResponse(endToEndId, spiStatus, LocalDateTime.now());
    }

    private void validateRequest(PixRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Dados do PIX sao obrigatorios");
        }
        if (request.getValor() == null) {
            throw new IllegalArgumentException("Valor do PIX e obrigatorio");
        }
        if (request.getValor().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Valor do PIX deve ser positivo");
        }
        if (request.getChavePix() == null || request.getChavePix().isBlank()) {
            throw new IllegalArgumentException("Chave PIX é obrigatória");
        }
    }

    private void checkNightTimeLimits(BigDecimal valor) {
        LocalTime horaAgora = LocalTime.now(FUSO_PIX);
        if (horaAgora.isBefore(FIM_HORARIO_NOTURNO)) {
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
