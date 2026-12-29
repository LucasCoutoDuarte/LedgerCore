# ADR 003: Idempotência em duas camadas e Transactional Outbox

**Status:** aceito

## Contexto

Clientes repetem requisições após timeouts, e a repetição pode chegar enquanto a primeira ainda executa. Além disso, gravar no PostgreSQL e publicar no RabbitMQ são operações separadas: se o processo cair entre as duas, uma delas se perde.

## Decisão: idempotência

1. `SET NX EX` no Redis adquire um lock por chave. Se já existir, a resposta é `409`.
2. `idempotency_keys` é consultada no PostgreSQL. Hash igual devolve o status e o JSON originais; hash diferente devolve `422`.
3. A movimentação e o registro da chave são confirmados na mesma transação. O lock é liberado depois do commit.

Detalhes que sustentam o fluxo:

- **O PostgreSQL é a garantia; o Redis é o porteiro.** Se o lock expirar ou se perder, a constraint `UNIQUE` desfaz a execução concorrente, e a aplicação devolve a resposta da vencedora.
- **O hash inclui a operação** (e o id da transação, no estorno), para a mesma chave não valer em endpoints diferentes. Os valores são normalizados: `10` e `10.00` são o mesmo pedido.
- **Somente sucessos são registrados.** Uma falha de negócio não movimentou nada, então a chave continua disponível.
- **O lock só é liberado por quem o adquiriu**, com um token conferido em script Lua.
- **Sem Redis, a escrita responde `503`.** É a leitura estrita do passo 1; a alternativa seria seguir apenas com o PostgreSQL.

## Decisão: outbox

- O evento é gravado em `outbox_events` na transação da movimentação.
- Um relay agendado lê os pendentes com `FOR UPDATE SKIP LOCKED`, publica e marca `published_at` somente com a confirmação do broker. Uma mensagem sem fila de destino também recebe `ack`, por isso o relay verifica as mensagens devolvidas (`mandatory`).
- O consumidor insere em `processed_events` com `ON CONFLICT DO NOTHING` na mesma transação dos registros de extrato. Uma repetição não insere nada e é ignorada.
- Após 3 tentativas, a mensagem vai para `ledger.statements.dlq`.

## Consequências

- A entrega é "pelo menos uma vez", com efeito único no consumidor.
- O extrato assíncrono atrasa pelo menos um ciclo do relay (500 ms).
- O relay mantém uma conexão durante a confirmação do lote, limitada a 5 s.
- Uma indisponibilidade do banco maior que as 3 tentativas leva mensagens válidas à DLQ, de onde precisam ser reenviadas manualmente.
- `idempotency_keys`, `outbox_events` e `processed_events` não têm expurgo.
