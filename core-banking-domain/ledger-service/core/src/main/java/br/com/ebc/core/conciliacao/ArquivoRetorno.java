// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.conciliacao;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "arquivo_retorno")
public class ArquivoRetorno {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    private String nomeArquivo;
    private String status; // PROCESSADO, ERRO
    private Integer totalLinhas;
    private Integer totalErros;
    
    @Column(name = "processado_em")
    private LocalDateTime processadoEm;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getNomeArquivo() { return nomeArquivo; }
    public void setNomeArquivo(String nomeArquivo) { this.nomeArquivo = nomeArquivo; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getTotalLinhas() { return totalLinhas; }
    public void setTotalLinhas(Integer totalLinhas) { this.totalLinhas = totalLinhas; }
    public Integer getTotalErros() { return totalErros; }
    public void setTotalErros(Integer totalErros) { this.totalErros = totalErros; }
    public LocalDateTime getProcessadoEm() { return processadoEm; }
    public void setProcessadoEm(LocalDateTime processadoEm) { this.processadoEm = processadoEm; }
}
