package br.com.ebc.kyc;

import java.time.LocalDate;

public class KycValidator {

    public boolean validateIdentity(String documentNumber, String selfieHash) {
        if (!isValidDocument(documentNumber)) return false;
        return verifyBiometrics(selfieHash);
    }

    private boolean isValidDocument(String doc) {
        return doc != null && doc.length() == 11 && !doc.matches("(\\d)\\1{10}");
    }

    private boolean verifyBiometrics(String hash) {
        // Simula chamada para API de reconhecimento facial
        return hash != null && hash.length() > 20;
    }
}
