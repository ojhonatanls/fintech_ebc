# PIX MED: replay, evidência e conciliação

1. `pix-domain` publica `PIX_MED_REFUND_STATUS_V1` com `refundId` e
   `statusSequence`; leitores inferem a sequência quando payload legado a omite.
2. `bff-mobile` pagina o histórico do core em lotes de dez, até duas páginas por
   transação, e conserva no máximo vinte devoluções no feed.
3. `aws-s3` valida o histórico e prepara manifest/lote local em
   `settlements/pix-med/`, com escopo `PIX_MED_CASE_EVIDENCE` e SHA-256.
4. `data-pipelines` incorpora `evidenceObjectKey` e `evidenceObjectSha256` ao
   relatório; o core persiste ambos e publica `PIX_MED_REFUND_RECONCILIATION_V1`
   pela outbox.

Sequências conhecidas: `ACCEPTED=1`, `PROCESSING=2`, `REJECTED=3`,
`COMPLETED=3`. A igualdade dos estados terminais não os torna equivalentes;
eventos com conflito de conteúdo são rejeitados. V33 cria a reconciliação e V35
amarra referência/hash à data, lote e digest do objeto. V31 indexa histórico.

Fontes: [`PixDevolucaoService`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/pix/PixDevolucaoService.java),
[`MobileFeedService`](../../bff-mobile/src/MobileFeedService.java),
[`bacen_regulatory_etl.py`](../../data-pipelines/bacen_regulatory_etl.py) e
[`data_lake_batch.py`](../../aws-s3/data_lake_batch.py).
