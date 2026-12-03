package br.com.ebc.kyc;

import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * Validador de Identidade (KYC - Know Your Customer)
 * Responsável por validar documentos brasileiros (CPF/CNH), biometria facial e restrições legais.
 */
public class KycValidator {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /**
     * Fluxo completo de validação de onboarding.
     */
    public KycResult validateFullOnboarding(String document, String birthDateStr, String selfieHash) {
        
        // 1. Validação Formal do Documento
        if (!isValidCPF(document)) {
            return new KycResult(false, "CPF_INVALIDO_ALGORITMO");
        }

        // 2. Validação de Idade Mínima (18 anos)
        try {
            LocalDate birthDate = LocalDate.parse(birthDateStr, DATE_FORMAT);
            if (Period.between(birthDate, LocalDate.now()).getYears() < 18) {
                return new KycResult(false, "IDADE_INFERIOR_18");
            }
        } catch (DateTimeParseException e) {
            return new KycResult(false, "DATA_NASCIMENTO_INVALIDA");
        }

        // 3. Verificação Biométrica (Hash comparison simulado)
        if (!verifyBiometricsIntegrity(selfieHash)) {
            return new KycResult(false, "FALHA_BIOMETRIA_LIVENESS");
        }

        // 4. Checagem em Listas Restritivas (PEP/Sanctions)
        if (isOnWatchList(document)) {
            return new KycResult(false, "CLIENTE_LISTA_RESTRITA_BACEN");
        }

        return new KycResult(true, "APROVADO_COMPLETO");
    }

    private boolean isValidCPF(String cpf) {
        if (cpf == null || cpf.length() != 11 || cpf.matches("(\\d)\\1{10}")) return false;
        
        // Algoritmo oficial de validação dos dígitos verificadores do CPF
        int[] weights1 = {10, 9, 8, 7, 6, 5, 4, 3, 2};
        int[] weights2 = {11, 10, 9, 8, 7, 6, 5, 4, 3, 2};
        
        int sum1 = 0, sum2 = 0;
        for (int i = 0; i < 9; i++) sum1 += Character.getNumericValue(cpf.charAt(i)) * weights1[i];
        for (int i = 0; i < 10; i++) sum2 += Character.getNumericValue(cpf.charAt(i)) * weights2[i];

        int digit1 = 11 - (sum1 % 11);
        int digit2 = 11 - (sum2 % 11);
        
        return (digit1 >= 10 ? 0 : digit1) == Character.getNumericValue(cpf.charAt(9)) &&
               (digit2 >= 10 ? 0 : digit2) == Character.getNumericValue(cpf.charAt(10));
    }

    private boolean verifyBiometricsIntegrity(String hash) {
        // Em produção: chama API de IA para detectar deepfakes e liveness
        return hash != null && hash.startsWith("SHA256_");
    }

    private boolean isOnWatchList(String doc) {
        // Simula consulta a API externa do Bacen/COAF
        return "12345678900".equals(doc); 
    }
}

class KycResult {
    private boolean approved;
    private String statusMessage;

    public KycResult(boolean approved, String statusMessage) {
        this.approved = approved;
        this.statusMessage = statusMessage;
    }
    public boolean isApproved() { return approved; }
    public String getStatusMessage() { return statusMessage; }
}
