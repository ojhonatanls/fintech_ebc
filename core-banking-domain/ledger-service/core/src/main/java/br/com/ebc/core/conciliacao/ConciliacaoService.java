// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.conciliacao;

import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Serviço de Conciliação Bancária (CNAB 400/240).
 * Processa arquivos de retorno de compensação de cheques, boletos e TEDs.
 */
@Service
public class ConciliacaoService {

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private ArquivoRetornoRepository arquivoRetornoRepository;

    @Transactional
    public void processarArquivoRetorno(String caminhoArquivo) {
        ArquivoRetorno registro = new ArquivoRetorno();
        registro.setNomeArquivo(caminhoArquivo);
        registro.setStatus("PROCESSANDO");
        registro.setProcessadoEm(LocalDateTime.now());
        arquivoRetornoRepository.save(registro);

        List<String> erros = new ArrayList<>();
        int linhasProcessadas = 0;

        try (BufferedReader br = new BufferedReader(new FileReader(caminhoArquivo))) {
            String linha;
            while ((linha = br.readLine()) != null) {
                linhasProcessadas++;
                // Pula header e trailer do CNAB
                if (linhasProcessadas == 1 || linha.startsWith("9")) continue;
                
                try {
                    processarLinhaDetalhe(linha);
                } catch (Exception e) {
                    erros.add("Erro na linha " + linhasProcessadas + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            registro.setStatus("ERRO_LEITURA");
            arquivoRetornoRepository.save(registro);
            throw new RuntimeException("Falha crítica ao ler arquivo de retorno", e);
        }

        registro.setStatus("SUCESSO");
        registro.setTotalLinhas(linhasProcessadas);
        registro.setTotalErros(erros.size());
        arquivoRetornoRepository.save(registro);
    }

    private void processarLinhaDetalhe(String linha) {
        // Formato CNAB simplificado: Tipo(1) | NossoNumero(10) | Valor(10) | CodigoBarras(20)
        if (linha.length() < 41) return;
        
        String tipoRegistro = linha.substring(7, 8); // Posição padrão CNAB
        String nossoNumero = linha.substring(50, 60).trim();
        double valor = Double.parseDouble(linha.substring(150, 165).trim()) / 100.0;

        if ("1".equals(tipoRegistro)) { // Baixa/Pagamento Confirmado
            Transacao t = transacaoRepository.findByNossoNumero(nossoNumero);
            if (t != null) {
                t.setStatus("COMPENSADO_BACEN");
                transacaoRepository.save(t);
            }
        }
    }
}
