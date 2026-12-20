# Testes

## Como executar

Com JDK 21 instalado:

```bash
./mvnw verify                          # todos os módulos
./mvnw -pl catalog-service -am verify  # um serviço
```

Sem JDK, só com Docker (o mesmo build num container Maven):

```bash
scripts/mvn.sh verify
scripts/mvn.sh -pl catalog-service -am verify
```

Os testes de integração usam **Testcontainers** e precisam de Docker: sobem PostgreSQL 17 e RabbitMQ 4.1
reais (as mesmas versões do Compose). O `scripts/mvn.sh` monta o socket do Docker no container do build para isso.

Total: **152 testes** em 5 módulos (observability 3, Catalog 48, Order 54, Notification 26, Gateway 21).

## Cenários de ponta a ponta no ambiente completo

Além da suíte automatizada, `scripts/resilience-scenarios.sh` roda contra o Docker Compose no ar e
confere 35 verificações: fluxo completo com trace e logs, timeout HTTP, Catalog fora do ar com circuit
breaker, RabbitMQ fora, Notification fora, falha no processamento com DLQ, mensagem malformada e
idempotência. Resultados e detalhes em [resilience.md](resilience.md#validação-no-ambiente-completo).

```bash
docker compose up -d --build --wait
scripts/resilience-scenarios.sh
```

O script cria dados de teste e para containers: rode-o num ambiente de teste.

## O que cada nível cobre

### Catalog Service

| Classe | Tipo | O que garante |
|---|---|---|
| `domain.ProductTest` | Unitário | Invariantes de `Product`: nome, descrição, preço, estoque, disponibilidade |
| `application.ProductServiceTest` | Unitário (Mockito) | Casos de uso: paginação normalizada, produto inexistente, exclusão, estoque |
| `presentation.ProductsApiIntegrationTest` | Integração (PostgreSQL) | API real: rotas, `Location`, validação, ProblemDetails no formato do ASP.NET, ordenação, 404 |
| `HealthProbesTest` | Integração (PostgreSQL) | `/actuator/health/*` e `/health*` em texto puro |
| `infrastructure.persistence.SchemaCompatibilityTest` | Integração (PostgreSQL) | Compatibilidade de banco com o .NET nos dois sentidos (abaixo) |

### Order Service

| Classe | Tipo | O que garante |
|---|---|---|
| `domain.OrderTest` | Unitário | Invariantes de `Order`: e-mail, itens, produto sem repetição, total, cancelamento único |
| `application.OrderServiceTest` | Unitário (Mockito) | Criação: preço do catálogo, itens somados, 422 com todos os motivos, Catalog fora do ar, evento no outbox na mesma transação |
| `infrastructure.catalog.CatalogHttpClientTest` | Integração (servidor HTTP real) | Cliente do Catalog: parse, 404, retry só em falhas transitórias, **timeout**, **Catalog indisponível**, circuit breaker |
| `presentation.OrdersApiIntegrationTest` | Integração (PostgreSQL) | API real com o Catalog simulado: 201, 400, 422, 503, cancelamento, pedido e evento gravados juntos, `X-Correlation-Id` |
| `HealthProbesTest` | Integração (PostgreSQL) | `/actuator/health/*` e `/health*` em texto puro |
| `infrastructure.persistence.SchemaCompatibilityTest` | Integração (PostgreSQL) | Compatibilidade de banco com o .NET, incluindo as tabelas do outbox do MassTransit |
| `infrastructure.messaging.OutboxRelayIntegrationTest` | Integração (PostgreSQL + RabbitMQ) | Evento entregue como JSON do contrato e apagado do outbox só depois da confirmação; sem fila de destino, espera no outbox |
| `infrastructure.messaging.BrokerDownIntegrationTest` | Integração (PostgreSQL, broker inacessível) | **RabbitMQ indisponível**: pedido aceito, evento espera no outbox, `/health` Degraded, readiness Healthy |

### Notification Service

| Classe | Tipo | O que garante |
|---|---|---|
| `application.OrderCreatedProcessorTest` | Unitário (Mockito) | Texto do e-mail igual ao da versão .NET, evento repetido ignorado, falha libera a reserva e repassa a exceção |
| `infrastructure.store.InMemoryNotificationStoreTest` | Unitário | Idempotência: reserva, liberação, notificações mais recentes primeiro |
| `infrastructure.email.SimulatedEmailSenderTest` | Unitário | E-mail mascarado nos logs |
| `infrastructure.messaging.OrderCreatedConsumptionIntegrationTest` | Integração (RabbitMQ) | Consumo real até `GET /api/notifications`, mesmo evento duas vezes = um e-mail, **falha no processamento**: 4 tentativas e DLQ, mensagem malformada na DLQ |
| `HealthProbesTest` | Integração (RabbitMQ) | `/actuator/health/*` e `/health*` em texto puro |

### Observabilidade

| Classe | Tipo | O que garante |
|---|---|---|
| `observability` · `JsonLogFormatterTest` | Unitário | Campos do log JSON em snake_case, campos ausentes omitidos, exceções, identificadores do evento |
| `OutboxRelayIntegrationTest.publishedMessageContinuesTheTraceThatCreatedTheOrder` (Order) | Integração (PostgreSQL + RabbitMQ) | O `traceparent` da requisição é gravado no outbox e a mensagem publicada continua o mesmo trace |
| `OrderCreatedConsumptionIntegrationTest.processingContinuesTheTraceFromTheMessage` (Notification) | Integração (RabbitMQ) | O processamento roda no trace do `traceparent` da mensagem |
| `HealthProbesTest.prometheusExposesMetricsWithoutHealthRequests` (Catalog, Order, Notification) | Integração | `/actuator/prometheus` com a métrica de negócio e sem as requisições de health check |
| `OrderServiceTest`, `ProductServiceTest`, `OrderCreatedProcessorTest` | Unitário | Métricas de negócio: pedidos, recusas por motivo, valor, notificações, duplicatas, falhas |
| `ProblemDetailTraceIdTest` (Catalog, Order) | Integração | Erros (404, 400) com o `traceId` W3C, como os ProblemDetails do ASP.NET |

Nos testes `@SpringBootTest`, o Spring Boot desliga a exportação de métricas e o tracing por padrão; os
testes acima usam `@AutoConfigureObservability`.

### API Gateway

| Classe | Tipo | O que garante |
|---|---|---|
| `GatewayRoutingTest` | Integração (gateway real, serviços falsos com o servidor HTTP do JDK) | Rotas com caminho, query, método e corpo preservados; Host do gateway; 404 sem encaminhar; correlation id gerado, repassado e sem duplicar; health sem encaminhar; CORS (preflight, origem desconhecida, headers expostos, requisição de origem não liberada encaminhada sem headers CORS) |
| `UpstreamUnavailableTest` | Integração (destino em porta fechada) | Serviço fora do ar: 502 com correlation id; gateway continua pronto |
| `HealthProbesTest` | Integração | `/actuator/health/*` |

## Compatibilidade com o front

O front do MicroCommerce (Vue) foi usado contra a pilha Java, no banco compartilhado e sem nenhuma
alteração nele: dashboard (contagens, totais, últimos pedidos, estoque baixo), painel de status dos
serviços, lista e detalhe de pedido com o acompanhamento. Foi essa validação que mostrou que o front
pede `Accept: application/json` também nos health checks; os `HealthProbesTest` mandam o mesmo header.

## Compatibilidade de banco com o .NET

Em cada serviço com banco, `SchemaCompatibilityTest` usa como referência o DDL extraído com `pg_dump`
de um banco real criado pelo EF Core (`src/test/resources/ef-core/*-schema.sql`) e prova que:

1. num banco criado pelo EF, o Flyway faz o baseline e aplica as migrations sem alterar schema nem dados;
2. um banco criado pelo Flyway é idêntico ao do EF (colunas, tipos, nulidade, constraints, índices) e
   registra a migration do .NET em `__EFMigrationsHistory`;
3. reiniciar o serviço não muda nada (migrations idempotentes).

**Validação com as duas implementações reais.** Além do teste automatizado, a troca foi validada com as
imagens .NET e Java, numa cópia do volume de dados real.

Catalog:

| Cenário | Resultado |
|---|---|
| Banco criado pelo .NET → Catalog Java | Pronto; os 8 produtos existentes listados; Flyway com baseline 0, V1 e V2 |
| O mesmo banco → Catalog .NET de novo | Pronto; os mesmos 8 produtos |
| Banco vazio → Catalog Java cria o schema e grava um produto | Pronto |
| O mesmo banco → Catalog .NET | Pronto, sem erro de migration; lê o produto do Java (JSON idêntico ao do Java) e grava outro |

Order:

| Cenário | Resultado |
|---|---|
| Banco criado pelo .NET → Order Java | Pronto; os 42 pedidos existentes listados; Flyway com baseline 0 e V1 a V4; pedido novo gravado com o evento no outbox |
| O mesmo banco → Order .NET de novo | Pronto, sem erro de migration; 43 pedidos. JSON idêntico ao do Java para um pedido antigo e para o criado pelo Java; cancela o pedido do Java |
| Volume vazio → Java cria os bancos e grava um pedido → Order .NET | Pronto, sem erro de migration; lê o pedido do Java; cria pedido (201) e recusa por estoque (422) chamando o **Catalog Java** |
