package br.com.ebc.pix.spi;

import java.math.BigDecimal;

public class SpiConnector {
    
    public String initiatePixTransfer(BigDecimal amount, String endToEndId) {
        if (amount.compareTo(new BigDecimal("100000")) > 0) {
            throw new SecurityException("Valor acima do limite SPI noturno");
        }
        return "SPI-ACK-" + System.currentTimeMillis();
    }
}
