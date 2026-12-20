# Resiliência

## Order → Catalog (HTTP)

Para aceitar um pedido, o Order consulta o Catalog: produto (nome e preço) e disponibilidade de
estoque. A chamada usa `RestClient` com Resilience4j, na mesma ordem do pipeline padrão do .NET
(`AddStandardResilienceHandler`), de fora para dentro:

| Camada | Configuração | Por quê |
|---|---|---|
| Retry | até 3 tentativas; espera de 200 ms, dobrando a cada nova tentativa | Falhas transitórias (rede, timeout, 5xx, 408, 429) costumam passar sozinhas. As duas chamadas são GET, idempotentes: repetir não duplica nada. |
| Circuit breaker | abre com metade das últimas 20 chamadas falhando (mínimo 10); fica aberto 15 s; 3 chamadas de teste ao meio-abrir | Com o Catalog fora, para de esperar timeouts e falha na hora. |
| Timeout por tentativa | 3 s até a resposta; 2 s para conectar | Uma resposta lenta não segura a requisição do cliente. |

Pior caso de uma chamada: 3 × 3 s + 200 ms + 400 ms, abaixo dos 10 s de limite total da versão .NET.
Os valores ficam em `catalog.*` no `application.yml` do Order.

**O que não é repetido:** 404 (o produto não existe, e o resultado é "não encontrado") e os demais 4xx
(erro na requisição, que não melhora repetindo).

**A transação do banco não espera a rede.** As chamadas ao Catalog acontecem antes de abrir a
transação; ela só cobre gravar o pedido e o evento no outbox.

### Comportamento esperado

| Cenário | Resposta ao cliente | Observação |
|---|---|---|
| Catalog responde normalmente | 201 | |
| Produto inexistente ou estoque insuficiente | 422 com todos os motivos | Nada é gravado |
| Catalog lento (acima de 3 s) | 503 depois de 3 tentativas | Cada tentativa é cortada no timeout |
| Catalog fora do ar (conexão recusada) | 503 depois de 3 tentativas | |
| Catalog respondendo 5xx | 503 depois de 3 tentativas; 201 se uma tentativa der certo | |
| Muitas falhas seguidas | 503 imediato, sem chamar o Catalog | Circuito aberto por 15 s |

Cobertura: `CatalogHttpClientTest`, contra um servidor HTTP real (o embutido do JDK), testa parse, 404,
retry só em falhas transitórias, timeout, conexão recusada e o circuito abrindo.

## Cliente → Gateway → serviços

O gateway não repete requisições: um POST repetido poderia criar um pedido em dobro, e quem sabe o que
é seguro repetir é o serviço (o Order repete só os GETs ao Catalog).

| Cenário | Resposta ao cliente | Validado em |
|---|---|---|
| Serviço de destino fora do ar | 502 em até 2 s (timeout de conexão) | `UpstreamUnavailableTest` e ambiente com o Catalog parado |
| Serviço sem responder | 504 depois de 30 s | Configuração (`response-timeout`) |
| Catalog fora, criação de pedido | 503 do Order, repassado pelo gateway | Ambiente |
| Serviços fora | O gateway continua pronto (`/health/ready` Healthy): cada serviço tem o próprio health check | `UpstreamUnavailableTest` |

## Order → RabbitMQ → Notification

A publicação passa pelo Transactional Outbox, e o consumo tem idempotência, retry e DLQ (detalhes em
[messaging.md](messaging.md)). Não há retry na publicação do pedido em si: o pedido é gravado uma vez, e
quem insiste é o publicador do outbox, que só repete a entrega do evento, nunca a operação de negócio.

| Cenário | Comportamento | Validado em |
|---|---|---|
| RabbitMQ fora do ar | Pedidos continuam sendo aceitos (201); o evento espera no outbox; o Order segue pronto e, depois de 30 s, o `/health` fica Degraded; o Notification fica não pronto (503) | `BrokerDownIntegrationTest` e ambiente com o broker parado |
| RabbitMQ de volta | O publicador entrega os eventos represados, em ordem; tudo volta a Healthy | Ambiente |
| Notification fora do ar | As mensagens ficam na fila durável do broker e são consumidas quando ele volta | Fila durável |
| Notification nunca subiu (fila inexistente) | A publicação é `mandatory`: o broker devolve a mensagem e o evento continua no outbox até a fila existir | `OutboxRelayIntegrationTest` |
| Falha ao processar o evento | 3 novas tentativas (500 ms, 1 s, 2 s); esgotadas, a mensagem vai para a DLQ | `OrderCreatedConsumptionIntegrationTest` |
| Mensagem malformada | Vai para a DLQ, sem travar a fila | `OrderCreatedConsumptionIntegrationTest` |
| Mesmo evento entregue duas vezes | Um único e-mail | `OrderCreatedConsumptionIntegrationTest` |

## Validação no ambiente completo

`scripts/resilience-scenarios.sh` executa os cenários contra o Docker Compose (parando, congelando e
religando containers de verdade) e confere cada resultado nas respostas HTTP, nos health checks, nas
métricas, nos traces do Tempo e nos logs do Loki. Resultado da execução da Etapa 8: **35 verificações,
todas passaram**.

| # | Cenário | Como é provocado | Resultado observado |
|---|---|---|---|
| 1 | Fluxo completo | Pedido pelo gateway | 201; notificação registrada; um trace com os 4 serviços, encontrado pelo `correlation.id`; logs do trace no Loki |
| 2 | **Timeout na comunicação HTTP** | `docker pause` no Catalog (aceita a conexão e não responde) | 503 depois de ~10 s: 3 tentativas cortadas em 3 s cada |
| 3 | **Catalog indisponível** | `docker stop` no Catalog | Gateway: 502 nas rotas do Catalog. Order: 503; depois de algumas falhas o circuito abre e a recusa sai em ~20 ms, sem chamar o Catalog; métrica `orders_rejected{reason="catalog_unavailable"}`; traces com erro no Tempo. Com o Catalog de volta, o circuito fecha e o pedido é aceito |
| 4 | **RabbitMQ indisponível** | `docker stop` no RabbitMQ | Pedido aceito (201); evento no outbox (`outbox_pending` = 1); Order pronto e, depois de 30 s, `/health` Degraded; Notification não pronto (503). Broker de volta: evento entregue e notificado, outbox zerado, tudo Healthy |
| 5 | **Notification indisponível** | `docker stop` no Notification | Pedido aceito; a mensagem espera na fila durável; consumida quando o Notification volta |
| 6 | **Falha no processamento de eventos** | Evento sem `orderId` publicado no exchange | 4 tentativas (`notifications_failed` +4) e a mensagem vai para a DLQ |
| 7 | Mensagem malformada | JSON inválido publicado no exchange | Vai para a DLQ sem travar a fila |
| 8 | Idempotência | O mesmo evento publicado duas vezes | Uma notificação; `notifications_duplicates_ignored` +1 |

O script cria dados de teste, para containers e deixa mensagens na DLQ: rode-o num ambiente de teste.
Na validação, ele rodou com o `docker-compose.yml` do projeto sobre **cópias** dos volumes, para não
tocar os dados compartilhados com a versão .NET.

## Limitação conhecida

**Sem reserva de estoque.** O Order consulta a disponibilidade, mas não baixa o estoque do Catalog:
dois pedidos simultâneos podem usar a mesma unidade. Resolver exige reserva com compensação (Saga), fora
do escopo, como na versão .NET.
