# Paginação e limites do feed

`GET /api/bff/mobile/home-feed` devolve um resumo, não o extrato completo. O BFF
ordena transações das contas e retém as dez mais recentes; os filtros web atuam
localmente e não pedem novas páginas.

Para cada transação PIX recebida, o BFF consulta
`/api/ledger/pix/devolucoes/{originalEndToEndId}?pagina=0&tamanhoPagina=10`.
Lê até duas páginas por transação, vinte itens por transação e vinte itens no
feed total. O core aceita página a partir de zero e tamanho de 1 a 100 (padrão 20).

Metadados de página e total podem faltar em payload legado. Se presentes, devem
concordar com a página e seus itens. Replay do mesmo `refundId` só é aceito com
conteúdo idêntico; página vazia antes do total indicado falha explicitamente.
Veja [`MobileFeedService`](../../bff-mobile/src/MobileFeedService.java) e
[o contrato HTTP](README.md#histórico-de-devoluções-pix).
