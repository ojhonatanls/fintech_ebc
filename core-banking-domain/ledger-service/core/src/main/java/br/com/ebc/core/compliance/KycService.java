// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.compliance;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.util.Random;

@Service
public class KycService {

    @Autowired
    private DocumentoRepository documentoRepository;

    // Simula consulta a bureaus de credito ou receita federal
    public boolean validarDocumento(String numeroDocumento) {
        // Logica complexa fake: se terminar em 0, é invalido
        if (numeroDocumento.endsWith("0")) {
            return false;
        }
        
        // Simula latencia de rede externa
        try {
            Thread.sleep(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        
        return true;
    }

    public boolean validarDocumentos(String cpf, String documentoUrl) {
        return documentoUrl != null && !documentoUrl.isBlank() && validarDocumento(cpf);
    }

    public DocumentoCliente salvarDocumento(Long clienteId, String tipo, String numero) {
        DocumentoCliente doc = new DocumentoCliente();
        doc.setClienteId(clienteId);
        doc.setTipo(tipo);
        doc.setNumero(numero);
        doc.setStatusValidacao("EM_ANALISE");
        
        DocumentoCliente salvo = documentoRepository.save(doc);
        
        // Dispara validacao assincrona (simulada aqui como sincrona para simplificar o fluxo inicial)
        boolean valido = validarDocumento(numero);
        
        salvo.setStatusValidacao(valido ? "APROVADO" : "REJEITADO");
        salvo.setDataValidacao(LocalDateTime.now());
        
        return documentoRepository.save(salvo);
    }
}
