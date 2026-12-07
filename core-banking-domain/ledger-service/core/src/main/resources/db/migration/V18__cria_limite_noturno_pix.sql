CREATE TABLE limite_noturno_pix (
    id          BIGSERIAL PRIMARY KEY,
    conta_id    BIGINT NOT NULL REFERENCES conta(id),
    data_janela DATE NOT NULL,
    total       NUMERIC(15,2) NOT NULL DEFAULT 0,
    CONSTRAINT uk_limite_noturno_pix_conta_janela UNIQUE (conta_id, data_janela),
    CONSTRAINT ck_limite_noturno_pix_total_nonnegative CHECK (total >= 0)
);
