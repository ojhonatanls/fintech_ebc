// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.investimento;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
public interface PosicaoRepository extends JpaRepository<PosicaoInvestimento, Long> {
    List<PosicaoInvestimento> findByCarteiraId(Long carteiraId);
}
