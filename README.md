# LedgerCore

Motor de transações e ledger financeiro de partidas dobradas em Java 21 e Spring Boot 3, com controle de concorrência no banco, idempotência em duas camadas e publicação confiável de eventos.

## O problema

Guardar saldo em uma coluna e atualizá-la a cada operação falha de formas conhecidas quando há dinheiro envolvido:

| Falha | Como o LedgerCore evita |
| --- | --- |
| Duas transferências simultâneas gastam o mesmo saldo | Lock pessimista nas contas e `CHECK (balance >= 0)` no banco |
| `A -> B` e `B -> A` travam uma à outra | Locks sempre adquiridos em ordem ascendente de `account_id` |
| O cliente repete a requisição após um timeout e paga duas vezes | `Idempotency-Key` com Redis (em voo) e PostgreSQL (definitivo) |
| Alguém altera o histórico e o saldo deixa de ser explicável | `ledger_entries` imutável por trigger; correção só por estorno |
| O saldo muda, mas o evento se perde (ou o contrário) | Transactional Outbox na mesma transação da movimentação |

## Arquitetura

```mermaid
flowchart LR
    C[Cliente] -->|Idempotency-Key| API[API REST]
    API --> R{{"Redis<br/>SET NX EX"}}
    R -->|chave em voo| E409[409 Conflict]
    R -->|lock adquirido| K[("idempotency_keys")]
    K -->|hash igual| REP[Resposta original]
    K -->|hash diferente| E422[422]
    K -->|chave nova| L["Lock ordenado<br/>FOR UPDATE por account_id"]
    subgraph TX [Uma única transação PostgreSQL]
        K
        L --> D["Double-entry ledger<br/>débito = crédito"]
        D --> O[("outbox_events")]
    end
    O -->|"relay<br/>SKIP LOCKED"| X[["RabbitMQ<br/>ledger.events"]]
    X --> Q[["ledger.statements"]]
    Q --> S["Consumer idempotente<br/>processed_events"]
    S --> SD[("statement_dispatches")]
    Q -->|3 falhas| DLQ[["ledger.statements.dlq"]]
```

O código segue os mesmos blocos: [`account`](src/main/java/com/ledgercore/account), [`ledger`](src/main/java/com/ledgercore/ledger), [`idempotency`](src/main/java/com/ledgercore/idempotency), [`outbox`](src/main/java/com/ledgercore/outbox) e [`statement`](src/main/java/com/ledgercore/statement).

## Decisões técnicas

- **Convenção de saldo.** O ledger adota a ótica do passivo da instituição: crédito aumenta o saldo do cliente, débito diminui. Todo depósito debita a conta `CLEARING` da moeda, que por isso fica negativa. ([ADR 001](docs/adr/001-double-entry-ledger-immutability.md))
- **Lock ordenado em uma única consulta.** `SELECT ... WHERE id IN (...) ORDER BY id FOR UPDATE`. ([ADR 002](docs/adr/002-deterministic-lock-ordering.md))
- **Virtual threads com pool fixo.** O HikariCP (20 conexões, `DB_POOL_SIZE`) limita a concorrência no banco. O excedente espera até 10 s sem ocupar thread do sistema operacional e depois recebe `503`. Cada requisição usa uma única conexão, então o pool não trava em si mesmo.
- **Só sucesso consome a chave.** Um erro de negócio desfaz a transação, e a mesma `Idempotency-Key` pode ser tentada de novo. ([ADR 003](docs/adr/003-idempotency-and-transactional-outbox.md))
- **Entrega pelo menos uma vez.** O relay só marca o evento como enviado depois que o broker confirma e roteia a mensagem. O consumidor descarta repetições.
- **Dinheiro é `BigDecimal` / `NUMERIC(19,4)`.** Mais de 4 casas decimais é rejeitado com `400`, nunca arredondado.

## Como executar

Requer Docker com Compose v2.

```bash
cp .env.example .env    # troque os valores "change-me"
docker compose up --build --detach --wait
```

| Recurso | Endereço |
| --- | --- |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Health | http://localhost:8080/actuator/health |
| RabbitMQ | http://localhost:15672 |

`docker compose down` encerra a stack; com `--volumes`, apaga também os dados.

## API

| Método e rota | Função | `Idempotency-Key` |
| --- | --- | --- |
| `POST /api/v1/accounts` | Cria conta de cliente | |
| `GET /api/v1/accounts/{id}` | Saldo e status | |
| `GET /api/v1/accounts/{id}/statement?from=&to=&page=&size=` | Extrato paginado (datas inclusivas, UTC) | |
| `POST /api/v1/deposits` | Depósito via conta `CLEARING` | obrigatório |
| `POST /api/v1/transfers` | Transferência entre clientes | obrigatório |
| `POST /api/v1/transactions/{id}/reverse` | Estorno compensatório | obrigatório |
| `GET /api/v1/ledger/reconcile` | Auditoria do ledger inteiro | |

Os erros seguem a RFC 9457 (`application/problem+json`):

| Status | Quando |
| --- | --- |
| `400` | Payload inválido, valor `<= 0`, moeda desconhecida ou `Idempotency-Key` ausente |
| `404` | Conta ou transação inexistente |
| `409` | Mesma chave em processamento, ou transação já estornada |
| `422` | Chave reutilizada com outro payload, saldo insuficiente, conta bloqueada, moeda divergente ou mesma conta |
| `503` | Redis ou PostgreSQL indisponível, ou pool esgotado |

A conta aceita qualquer moeda ISO-4217 (`BRL` por padrão). Depósitos exigem uma conta `CLEARING` na moeda, e as migrations criam as de `BRL`, `USD` e `EUR`.

### Exemplos

Os exemplos usam [`jq`](https://jqlang.org) para extrair os ids.

```bash
API=http://localhost:8080/api/v1
JSON='Content-Type: application/json'

ANA=$(curl -s $API/accounts -H "$JSON" -d '{"ownerName":"Ana","documentId":"DOC-1"}' | jq -r .id)
BIA=$(curl -s $API/accounts -H "$JSON" -d '{"ownerName":"Bia","documentId":"DOC-2"}' | jq -r .id)

curl -s $API/deposits -H "$JSON" -H 'Idempotency-Key: dep-1' \
  -d "{\"accountId\":\"$ANA\",\"amount\":100.00}"
```

Testando a idempotência:

```bash
BODY="{\"sourceAccountId\":\"$ANA\",\"targetAccountId\":\"$BIA\",\"amount\":30.00}"

# 1ª chamada: 201, movimenta 30.00
curl -i $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "$BODY"

# Repetição: mesmo status e mesmo JSON, com Idempotency-Replayed: true. O saldo não muda.
curl -i $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "$BODY"

# Mesma chave com outro valor: 422
curl -i $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "${BODY/30.00/31.00}"
```

Estorno, extrato e auditoria:

```bash
TX=$(curl -s $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "$BODY" | jq -r .id)
curl -s -X POST $API/transactions/$TX/reverse -H 'Idempotency-Key: rev-1'
curl -s "$API/accounts/$ANA/statement?from=2026-01-01&size=10"
curl -s $API/ledger/reconcile
```

## Testes

Requer JDK 21 ou superior e Docker em execução. O Testcontainers sobe PostgreSQL, Redis e RabbitMQ reais.

```bash
./mvnw clean verify    # unitários e integração
./mvnw test            # só unitários, sem Docker
```

| Suíte | O que verifica |
| --- | --- |
| [`ConcurrencyIT`](src/test/java/com/ledgercore/ConcurrencyIT.java) | 40 transferências disputando saldo para 10; 100 transferências cruzadas; mistura de depósitos, transferências e estornos |
| [`IdempotencyIT`](src/test/java/com/ledgercore/idempotency/IdempotencyIT.java) | Repetição sequencial e simultânea, `409`, `422` e perda do lock no Redis |
| [`LedgerImmutabilityIT`](src/test/java/com/ledgercore/LedgerImmutabilityIT.java) | `UPDATE`, `DELETE` e `TRUNCATE` rejeitados; transação desbalanceada recusada no commit |
| [`ReversalIT`](src/test/java/com/ledgercore/ReversalIT.java) | Lançamentos compensatórios e estorno duplicado, inclusive simultâneo |
| [`OutboxMessagingIT`](src/test/java/com/ledgercore/outbox/OutboxMessagingIT.java) | Outbox até o consumidor, mensagens duplicadas, DLQ, evento sem rota e ordem de locks do consumidor |
| [`AccountApiIT`](src/test/java/com/ledgercore/AccountApiIT.java) | Extrato, validações, conta bloqueada, health e Swagger |

Cada teste de integração termina chamando `/api/v1/ledger/reconcile` e exigindo um ledger íntegro.

## Tasks e dificuldades

O trabalho foi dividido em quatro marcos: setup e domínio; motor transacional; testes; Docker, CI e documentação. As decisões, os obstáculos reais e o estado de cada verificação estão em [`docs/TASKS_AND_CHALLENGES.md`](docs/TASKS_AND_CHALLENGES.md).

## Limites conhecidos

- Não há autenticação. A API não deve ser exposta fora de um ambiente controlado.
- Não há endpoint para bloquear contas. O status `BLOCKED` é respeitado, mas precisa ser definido no banco.
- Todos os depósitos de uma moeda disputam a mesma linha `CLEARING`, o que os serializa.
- A reconciliação percorre o ledger inteiro. Com muito volume, precisaria de saldos de fechamento por período.
