// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FaturaCartaoItemRepository extends JpaRepository<FaturaCartaoItem, Long> {

    List<FaturaCartaoItem> findByFaturaIdOrderByCompraEmAsc(Long faturaId);
}
