// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.keys;

import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class PixKeyManager {
    
    public String registerKey(String keyType, String keyValue, Long accountId) {
        validateKey(keyType, keyValue);
        String ownerId = UUID.randomUUID().toString();
        sendToBacenDict(keyValue, ownerId);
        return ownerId;
    }

    private void validateKey(String type, String value) {
        if ("CPF".equals(type) && value.length() != 11) {
            throw new IllegalArgumentException("Chave CPF invalida");
        }
        if ("EMAIL".equals(type) && !value.contains("@")) {
            throw new IllegalArgumentException("Chave Email invalida");
        }
    }

    private void sendToBacenDict(String key, String owner) {
        System.out.println("Enviando chave PIX para o DICT do Banco Central...");
    }

    public void removeKey(String keyType, String keyValue, Long accountId) {
        System.out.println("Solicitando remocao de chave PIX do DICT para a conta " + accountId);
    }
}
