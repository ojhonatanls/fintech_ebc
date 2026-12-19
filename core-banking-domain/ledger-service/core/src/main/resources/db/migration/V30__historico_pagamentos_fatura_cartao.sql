CREATE INDEX idx_transacao_pagamento_fatura_cartao
    ON transacao (fatura_id, criado_em DESC, id DESC)
    WHERE tipo = 'PAGAMENTO_FATURA_CARTAO'
      AND status = 'CONCLUIDA';
