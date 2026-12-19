CREATE INDEX idx_pix_devolucao_cliente_historico
    ON pix_devolucao (
        transacao_original_id,
        cliente_id,
        criado_em DESC,
        id DESC
    );
