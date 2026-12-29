# LedgerCore

[![CI](https://github.com/LucasCoutoDuarte/LedgerCore/actions/workflows/ci.yml/badge.svg)](https://github.com/LucasCoutoDuarte/LedgerCore/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 3.5](https://img.shields.io/badge/Spring_Boot-3.5-6DB33F)
![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-4169E1)
![Redis 7](https://img.shields.io/badge/Redis-7-DC382D)
![RabbitMQ 3.13](https://img.shields.io/badge/RabbitMQ-3.13-FF6600)

API que movimenta dinheiro entre contas sem perder, duplicar ou inventar um centavo, mesmo com requisições simultâneas, cliques repetidos e falhas no meio do caminho.

É um backend de estudo e portfólio que implementa o núcleo de um sistema financeiro: contas, depósitos, transferências, estornos, extrato e auditoria, sobre um **ledger de partidas dobradas**. Nesse modelo contábil, todo valor que sai de uma conta entra em outra, e o histórico nunca é apagado.

**Navegação:** [Destaques](#destaques) · [Tecnologias](#tecnologias-e-como-foram-usadas) · [Arquitetura](#arquitetura) · [Instalação](#instalação) · [Como usar](#como-usar) · [API](#referência-da-api) · [Testes](#testes)

## Destaques

| Problema real | Solução implementada | Prova |
| --- | --- | --- |
| Duas transferências gastam o mesmo saldo | Bloqueio das contas no banco e `CHECK` de saldo não negativo | 40 transferências disputam saldo para 10, e só 10 passam |
| `A → B` e `B → A` ao mesmo tempo travam uma à outra | Contas sempre bloqueadas na mesma ordem | 100 transferências cruzadas terminam sem deadlock |
| O cliente repete a requisição e paga duas vezes | Chave de idempotência em Redis e PostgreSQL | Requisições simultâneas com a mesma chave debitam uma vez |
| Alguém altera o histórico | Triggers que tornam os lançamentos imutáveis | `UPDATE`, `DELETE` e `TRUNCATE` são recusados pelo banco |
| O saldo muda, mas o evento se perde | Evento gravado na mesma transação do saldo | Evento sem destino continua pendente até ser entregue |

Cada linha tem teste automatizado contra PostgreSQL, Redis e RabbitMQ reais, não simulados. São 47 testes: 15 unitários e 32 de integração.

### Um bug real que os testes encontraram

A primeira execução com containers reais revelou um deadlock. As transferências bloqueavam as contas em ordem, mas o consumidor de eventos não: ao gravar o extrato, as chaves estrangeiras também bloqueavam essas contas, em outra ordem. A causa foi reproduzida em um PostgreSQL isolado, corrigida e coberta por um teste que falhava antes da correção. A investigação está em [`TASKS_AND_CHALLENGES.md`](docs/TASKS_AND_CHALLENGES.md).

## Tecnologias e como foram usadas

### Java 21

- **Virtual threads** atendem as requisições. Quem espera o banco não ocupa uma thread do sistema operacional.
- **Sealed interface e records** modelam os [eventos do ledger](src/main/java/com/ledgercore/outbox/LedgerEvent.java). Um `switch` sobre o tipo da transação escolhe o evento, e o compilador acusa se um tipo ficar sem tratamento.
- **`BigDecimal`** representa todo valor monetário. Não há `double` nem `float`, que introduzem erros de arredondamento. Valores com mais de 4 casas são recusados, nunca arredondados.

### Spring Boot 3.5

- **Spring Web e Validation** expõem a API REST e validam a entrada. Os erros seguem o formato padronizado da RFC 9457.
- **Spring Data JPA e Hibernate** persistem contas e lançamentos. O bloqueio das contas é SQL nativo, porque o Hibernate gera `FOR NO KEY UPDATE` no PostgreSQL, e o projeto exige `FOR UPDATE`.
- **Transações** têm um limite claro: o [`LedgerService`](src/main/java/com/ledgercore/ledger/LedgerService.java) só executa dentro da transação aberta pela camada de idempotência. Saldo, lançamentos, evento e chave são confirmados juntos ou não são.
- **Actuator e springdoc** fornecem o health check e a documentação interativa (Swagger UI).

### PostgreSQL 16

O banco garante as regras críticas por conta própria, mesmo que o código Java tenha um erro:

- **`SELECT … ORDER BY id FOR UPDATE`** bloqueia as contas em uma ordem fixa, o que evita saldo negativo e deadlock.
- **Triggers** recusam qualquer alteração em `ledger_entries` e conferem, no commit, se débitos e créditos somam zero ([migration V2](src/main/resources/db/migration/V2__enforce_ledger_integrity.sql)).
- **`NUMERIC(19,4)`** guarda os valores com precisão exata.
- **`FOR UPDATE SKIP LOCKED`** permite que várias instâncias publiquem eventos sem disputar as mesmas linhas.

O **Flyway** versiona o schema: as [quatro migrations](src/main/resources/db/migration) rodam sozinhas quando a aplicação inicia.

### Redis 7

O Redis é a primeira barreira contra requisições duplicadas. Antes de processar, a API reserva a `Idempotency-Key` com `SET NX EX`. Se outra requisição com a mesma chave estiver em andamento, a resposta é `409`. Um script Lua libera a reserva somente se ela ainda pertencer a quem a criou.

O Redis pode perder dados, então não é a garantia final. A resposta definitiva fica no PostgreSQL, com chave única ([`IdempotencyService`](src/main/java/com/ledgercore/idempotency/IdempotencyService.java)).

### RabbitMQ 3.13

O RabbitMQ entrega os eventos a quem gera os registros de extrato, sem atrasar a resposta ao cliente:

- **Transactional Outbox:** o evento é gravado no banco junto com o saldo, e um [processo separado](src/main/java/com/ledgercore/outbox/OutboxRelay.java) o publica. Se o RabbitMQ cair, os eventos esperam no banco.
- **Publisher confirms:** o evento só é marcado como enviado depois que o broker o confirma e o encaminha a uma fila.
- **Consumidor idempotente:** uma mensagem repetida é reconhecida e descartada.
- **Dead letter queue:** após 3 falhas, a mensagem vai para uma fila separada, para análise, em vez de se perder.

### Testes, Docker e CI

- **JUnit 5 e Testcontainers** sobem os três serviços reais em containers a cada execução.
- **Docker** gera a imagem em duas etapas: a final leva só o JRE e a aplicação, que roda sem usuário root.
- **Docker Compose** sobe a stack inteira com um comando, na ordem certa, usando health checks.
- **GitHub Actions** executa todos os testes e sobe a stack completa a cada push na `main` e a cada pull request.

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

| Pacote | Responsabilidade |
| --- | --- |
| [`account`](src/main/java/com/ledgercore/account) | Contas, saldo e bloqueio ordenado |
| [`ledger`](src/main/java/com/ledgercore/ledger) | Depósito, transferência, estorno, extrato e reconciliação |
| [`idempotency`](src/main/java/com/ledgercore/idempotency) | Execução única por chave |
| [`outbox`](src/main/java/com/ledgercore/outbox) | Eventos e publicação no RabbitMQ |
| [`statement`](src/main/java/com/ledgercore/statement) | Consumidor que gera os registros de extrato |
| [`shared`](src/main/java/com/ledgercore/shared) | Dinheiro e tratamento de erros |

As decisões e as alternativas descartadas estão registradas em três ADRs:

1. [Partidas dobradas e imutabilidade](docs/adr/001-double-entry-ledger-immutability.md)
2. [Ordem determinística de bloqueio](docs/adr/002-deterministic-lock-ordering.md)
3. [Idempotência e Transactional Outbox](docs/adr/003-idempotency-and-transactional-outbox.md)

## Instalação

Você só precisa do [Git](https://git-scm.com/downloads) e do [Docker](https://docs.docker.com/get-started/get-docker/) com Compose v2. Java, PostgreSQL, Redis e RabbitMQ rodam dentro dos containers.

**1. Baixe o projeto**

```bash
git clone https://github.com/LucasCoutoDuarte/LedgerCore.git
cd LedgerCore
```

**2. Crie o arquivo de configuração**

```bash
cp .env.example .env
```

Abra o `.env` e troque os três valores `change-me` por senhas suas. Esse arquivo não vai para o Git.

**3. Suba a aplicação**

```bash
docker compose up --build --detach --wait
```

A primeira execução demora mais, porque baixa as imagens e compila o projeto. Quando o comando termina sem erro, tudo está pronto:

| Recurso | Endereço |
| --- | --- |
| Documentação interativa (Swagger UI) | http://localhost:8080/swagger-ui.html |
| Estado da aplicação | http://localhost:8080/actuator/health |
| Painel do RabbitMQ (usuário e senha do `.env`) | http://localhost:15672 |

**Para encerrar**

```bash
docker compose down              # mantém os dados
docker compose down --volumes    # apaga também os dados
```

<details>
<summary><b>Problemas comuns</b></summary>

| Sintoma | Solução |
| --- | --- |
| `defina DB_PASSWORD no arquivo .env` | O `.env` não existe ou está sem a senha. Refaça o passo 2 |
| Porta 8080 ou 15672 em uso | Mude `APP_PORT` ou `RABBITMQ_UI_PORT` no `.env` |
| Erro de autenticação depois de trocar uma senha | Os volumes guardam a senha antiga. `docker compose down --volumes` resolve, mas apaga os dados |
| Outro erro ao iniciar | Veja os logs com `docker compose logs app` |

</details>

## Como usar

O caminho mais simples é o [Swagger UI](http://localhost:8080/swagger-ui.html): abra uma operação, clique em **Try it out**, preencha e envie.

Pelo terminal, o roteiro abaixo cria duas contas, deposita, transfere, repete a transferência, estorna e audita o resultado.

<details open>
<summary><b>Windows (PowerShell)</b></summary>

```powershell
$api = 'http://localhost:8080/api/v1'
function Send($path, $key, $body) {
    Invoke-RestMethod "$api/$path" -Method Post -ContentType 'application/json' `
        -Headers @{ 'Idempotency-Key' = $key } -Body ($body | ConvertTo-Json)
}

# Duas contas
$ana = Send 'accounts' 'conta-ana' @{ ownerName = 'Ana'; documentId = 'DOC-1' }
$bia = Send 'accounts' 'conta-bia' @{ ownerName = 'Bia'; documentId = 'DOC-2' }

# Ana recebe 100 e transfere 30 para Bia
Send 'deposits' 'dep-1' @{ accountId = $ana.id; amount = 100 }
$pedido = @{ sourceAccountId = $ana.id; targetAccountId = $bia.id; amount = 30 }
$tr = Send 'transfers' 'tr-1' $pedido

# Repetir com a mesma chave devolve a mesma transação e não move dinheiro
(Send 'transfers' 'tr-1' $pedido).id -eq $tr.id    # True
(Invoke-RestMethod "$api/accounts/$($ana.id)").balance    # 70

# Estorno, extrato e auditoria
Send "transactions/$($tr.id)/reverse" 'rev-1' @{}
Invoke-RestMethod "$api/accounts/$($ana.id)/statement" | ConvertTo-Json -Depth 5
Invoke-RestMethod "$api/ledger/reconcile"
```

</details>

<details>
<summary><b>Linux e macOS (Bash, requer <a href="https://jqlang.org">jq</a>)</b></summary>

```bash
API=http://localhost:8080/api/v1
JSON='Content-Type: application/json'

# Duas contas
ANA=$(curl -s $API/accounts -H "$JSON" -d '{"ownerName":"Ana","documentId":"DOC-1"}' | jq -r .id)
BIA=$(curl -s $API/accounts -H "$JSON" -d '{"ownerName":"Bia","documentId":"DOC-2"}' | jq -r .id)

# Ana recebe 100 e transfere 30 para Bia
curl -s $API/deposits -H "$JSON" -H 'Idempotency-Key: dep-1' \
  -d "{\"accountId\":\"$ANA\",\"amount\":100.00}"
BODY="{\"sourceAccountId\":\"$ANA\",\"targetAccountId\":\"$BIA\",\"amount\":30.00}"
curl -i $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "$BODY"

# Repetir com a mesma chave: mesmo JSON, com o cabeçalho Idempotency-Replayed: true
curl -i $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "$BODY"

# Mesma chave com outro valor: 422
curl -i $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "${BODY/30.00/31.00}"

# Estorno, extrato e auditoria
TX=$(curl -s $API/transfers -H "$JSON" -H 'Idempotency-Key: tr-1' -d "$BODY" | jq -r .id)
curl -s -X POST $API/transactions/$TX/reverse -H 'Idempotency-Key: rev-1'
curl -s "$API/accounts/$ANA/statement"
curl -s $API/ledger/reconcile
```

</details>

A auditoria responde `consistent: true` quando todos os saldos batem com o histórico de lançamentos.

A `Idempotency-Key` é um texto único escolhido por quem chama. Para rodar o roteiro de novo, use chaves novas: `dep-1` com outra conta seria recusada com `422`.

## Referência da API

| Método e rota | Função | `Idempotency-Key` |
| --- | --- | --- |
| `POST /api/v1/accounts` | Cria conta de cliente | |
| `GET /api/v1/accounts/{id}` | Saldo e status | |
| `GET /api/v1/accounts/{id}/statement?from=&to=&page=&size=` | Extrato paginado (datas inclusivas, UTC) | |
| `POST /api/v1/deposits` | Depósito | obrigatória |
| `POST /api/v1/transfers` | Transferência entre clientes | obrigatória |
| `POST /api/v1/transactions/{id}/reverse` | Estorno por lançamento compensatório | obrigatória |
| `GET /api/v1/ledger/reconcile` | Auditoria do ledger inteiro | |

| Status | Quando |
| --- | --- |
| `400` | Payload inválido, valor `<= 0`, moeda desconhecida ou `Idempotency-Key` ausente |
| `404` | Conta ou transação inexistente |
| `409` | Mesma chave em processamento, ou transação já estornada |
| `422` | Chave reutilizada com outro payload, saldo insuficiente, conta bloqueada, moeda divergente, mesma conta ou tentativa de estornar um estorno |
| `503` | Redis ou PostgreSQL indisponível, ou conexões esgotadas |

A conta aceita qualquer moeda ISO-4217 (`BRL` por padrão). Depósitos funcionam em `BRL`, `USD` e `EUR`, que já têm a conta interna de contrapartida (`CLEARING`).

## Testes

Requer JDK 21 ou superior e Docker em execução. O Maven não precisa ser instalado. No Windows, use `.\mvnw.cmd` no lugar de `./mvnw`.

```bash
./mvnw clean verify    # unitários e integração
./mvnw test            # só unitários, sem Docker
```

| Suíte | O que verifica |
| --- | --- |
| [`ConcurrencyIT`](src/test/java/com/ledgercore/ConcurrencyIT.java) | Disputa de saldo, transferências cruzadas e mistura de depósitos, transferências e estornos |
| [`IdempotencyIT`](src/test/java/com/ledgercore/idempotency/IdempotencyIT.java) | Repetição sequencial e simultânea, `409`, `422` e perda do lock no Redis |
| [`LedgerImmutabilityIT`](src/test/java/com/ledgercore/LedgerImmutabilityIT.java) | `UPDATE`, `DELETE` e `TRUNCATE` recusados; transação desbalanceada barrada no commit |
| [`ReversalIT`](src/test/java/com/ledgercore/ReversalIT.java) | Lançamentos compensatórios e estorno duplicado, inclusive simultâneo |
| [`OutboxMessagingIT`](src/test/java/com/ledgercore/outbox/OutboxMessagingIT.java) | Caminho do evento até o consumidor, duplicatas, DLQ, evento sem rota e ordem de locks |
| [`AccountApiIT`](src/test/java/com/ledgercore/AccountApiIT.java) | Extrato, validações, conta bloqueada, health e Swagger |

Cada teste de integração termina auditando o ledger inteiro e exigindo que ele esteja íntegro.

## Limites conhecidos

- Não há autenticação. A API não deve ser exposta fora de um ambiente controlado.
- Não há endpoint para bloquear contas. O status `BLOCKED` é respeitado, mas precisa ser definido no banco.
- Todos os depósitos de uma moeda disputam a mesma conta `CLEARING`, o que os serializa.
- A auditoria percorre o ledger inteiro. Com muito volume, precisaria de saldos de fechamento por período.

## Autor

Lucas Couto Duarte · [github.com/LucasCoutoDuarte](https://github.com/LucasCoutoDuarte)
