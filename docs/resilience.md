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

## Limitação conhecida

**Sem reserva de estoque.** O Order consulta a disponibilidade, mas não baixa o estoque do Catalog:
dois pedidos simultâneos podem usar a mesma unidade. Resolver exige reserva com compensação (Saga), fora
do escopo, como na versão .NET.
