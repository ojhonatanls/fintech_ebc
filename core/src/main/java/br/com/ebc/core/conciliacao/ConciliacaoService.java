package br.com.ebc.core.conciliacao;

import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class ConciliacaoService {

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private ArquivoRetornoRepository arquivoRetornoRepository;

    @Transactional
    public void processarArquivo(String caminhoArquivo) {
        ArquivoRetorno registro = new ArquivoRetorno();
        registro.setNomeArquivo(caminhoArquivo);
        registro.setStatus("PROCESSANDO");
        registro.setProcessadoEm(LocalDateTime.now());
        arquivoRetornoRepository.save(registro);

        List<String> erros = new ArrayList<>();
        int linhas = 0;

        try (BufferedReader br = new BufferedReader(new FileReader(caminhoArquivo))) {
            String linha;
            while ((linha = br.readLine()) != null) {
                linhas++;
                try {
                    processarLinha(linha);
                } catch (Exception e) {
                    erros.add("Erro na linha " + linhas + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            registro.setStatus("ERRO");
            registro.setTotalErros(1);
            arquivoRetornoRepository.save(registro);
            throw new RuntimeException("Falha ao ler arquivo", e);
        }

        registro.setStatus("PROCESSADO");
        registro.setTotalLinhas(linhas);
        registro.setTotalErros(erros.size());
        arquivoRetornoRepository.save(registro);
    }

    private void processarLinha(String linha) {
        // Formato CNAB simplificado: Tipo(1) | NossoNumero(10) | Valor(10) | CodigoBarras(20)
        if (linha.length() < 41) return;
        
        String tipo = linha.substring(0, 1);
        String nossoNumero = linha.substring(1, 11).trim();
        double valor = Double.parseDouble(linha.substring(11, 21).trim()) / 100.0;
        String codigoBarras = linha.substring(21, 41).trim();

        if ("1".equals(tipo)) { // Baixa/Pagamento
            Transacao t = transacaoRepository.findByNossoNumero(nossoNumero);
            if (t != null) {
                t.setStatus("COMPENSADO");
                t.setCodigoBarras(codigoBarras);
                transacaoRepository.save(t);
            }
        }
    }
}
