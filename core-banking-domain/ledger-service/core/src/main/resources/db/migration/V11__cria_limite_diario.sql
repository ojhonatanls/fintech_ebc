CREATE TABLE limite_diario (
    id         BIGSERIAL PRIMARY KEY,
    conta_id   BIGINT NOT NULL REFERENCES conta(id),
    data       DATE NOT NULL,
    total      NUMERIC(15,2) NOT NULL DEFAULT 0,
    UNIQUE (conta_id, data)
);
