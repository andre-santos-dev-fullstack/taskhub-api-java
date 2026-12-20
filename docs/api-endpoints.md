# Endpoints

Os contratos são os mesmos da versão .NET: mesmas rotas, mesmo JSON (camelCase, datas ISO 8601 em
UTC) e mesmos status. O front do MicroCommerce funciona com qualquer uma das duas implementações.

Swagger de cada serviço em `/swagger` (ex.: http://localhost:5001/swagger).

## API Gateway (porta 5000)

Ponto de entrada do front. Encaminha sem reescrever o caminho e sem regra de negócio:

| Caminho público | Destino |
|---|---|
| `/api/products` e `/api/products/**` | Catalog Service |
| `/api/orders` e `/api/orders/**` | Order Service |
| qualquer outro | 404, sem encaminhar (`/api/notifications` também: o front consulta o Notification direto) |

| Comportamento | Detalhe |
|---|---|
| Host preservado | O serviço recebe o `Host` do gateway, e o `Location` dos 201 aponta para o endereço público |
| `X-Correlation-Id` | Repassa o do cliente ou gera um; devolve na resposta, sem duplicar quando o serviço já o devolve |
| CORS | Origens `http://localhost:3000` e `http://localhost:5173` (`CORS_ALLOWED_ORIGINS`); expõe `X-Correlation-Id` e `Location`; o preflight é respondido pelo próprio gateway. Como no ASP.NET, requisição de origem não liberada segue para o serviço, só sem os headers CORS (quem bloqueia é o navegador): o front atrás do proxy do Vite, em outra porta, continua funcionando |
| Serviço fora do ar | 502 Bad Gateway |
| Serviço sem resposta em 30 s | 504 Gateway Timeout |
| `/health`, `/health/ready`, `/health/live` | `Healthy`: o gateway não tem dependências próprias e não encaminha essas rotas |

Diferença conhecida: o preflight CORS responde 200 (no .NET, 204); o navegador aceita qualquer 2xx.

## Catalog Service (`/api/products`)

| Método | Rota | Descrição | Respostas |
|---|---|---|---|
| `POST` | `/api/products` | Cadastra produto | 201 + `Location`, 400 |
| `GET` | `/api/products?page=1&pageSize=20` | Lista por nome; `pageSize` de 1 a 100; só o array, sem total | 200 |
| `GET` | `/api/products/{id}` | Consulta produto | 200, 404 |
| `PUT` | `/api/products/{id}` | Atualiza nome, descrição e preço (não o estoque) | 200, 400, 404 |
| `DELETE` | `/api/products/{id}` | Exclui produto (exclusão física) | 204, 404 |
| `GET` | `/api/products/{id}/availability?quantity=n` | Informa se há estoque; `quantity` padrão 1, deve ser > 0 | 200, 400, 404 |
| `PUT` | `/api/products/{id}/stock` | Define (não soma) a quantidade em estoque | 200, 400, 404 |

Um `{id}` que não é UUID responde 404, como a restrição de rota `{id:guid}` do .NET.

**Produto**

```json
{
  "id": "8eb7b39f-...", "name": "Teclado mecânico", "description": "ABNT2",
  "price": 349.90, "stockQuantity": 10,
  "createdAt": "2026-12-19T01:06:00.123456Z", "updatedAt": null
}
```

| Campo de entrada | Regra |
|---|---|
| `name` | obrigatório, até 200 caracteres |
| `description` | opcional, até 1000 caracteres; em branco vira `null` |
| `price` | de 0,01 a 1.000.000.000 |
| `stockQuantity` / `quantity` | ≥ 0 (ausente vale 0) |

**Disponibilidade**

```json
{ "productId": "8eb7b39f-...", "requestedQuantity": 3, "availableQuantity": 10, "isAvailable": true }
```

## Order Service (`/api/orders`)

| Método | Rota | Descrição | Respostas |
|---|---|---|---|
| `POST` | `/api/orders` | Cria pedido depois de validar cada item no Catalog | 201 + `Location`, 400, 422, 503 |
| `GET` | `/api/orders?page=1&pageSize=20` | Lista do mais recente para o mais antigo; `pageSize` de 1 a 100 | 200 |
| `GET` | `/api/orders/{id}` | Consulta pedido | 200, 404 |
| `POST` | `/api/orders/{id}/cancel` | Cancela pedido; 400 se já estiver cancelado | 200, 400, 404 |

**Criação**

```json
{ "customerEmail": "ana@exemplo.com", "items": [ { "productId": "8eb7b39f-...", "quantity": 2 } ] }
```

- O preço vem sempre do Catalog, nunca do cliente, e fica gravado no item (snapshot).
- Itens repetidos do mesmo produto viram uma linha só, com as quantidades somadas.
- Para cada produto, o Order consulta `GET /api/products/{id}` e `GET /api/products/{id}/availability`.
- Produto inexistente, item sem produto ou estoque insuficiente: **422** com todos os motivos de uma vez.
- Catalog fora do ar (depois das novas tentativas) ou com o circuito aberto: **503**.

| Campo de entrada | Regra |
|---|---|
| `customerEmail` | obrigatório, e-mail válido, até 254 caracteres |
| `items` | ao menos um |
| `items[].quantity` | de 1 a 1000 |

**Pedido**

```json
{
  "id": "186676af-...", "customerEmail": "ana@exemplo.com", "status": "Created",
  "totalAmount": 699.80, "createdAt": "2026-12-19T01:11:59.123456Z", "cancelledAt": null,
  "items": [ { "productId": "8eb7b39f-...", "productName": "Teclado mecânico",
               "unitPrice": 349.90, "quantity": 2, "subtotal": 699.80 } ]
}
```

`status` é `Created` ou `Cancelled`.

**Correlação.** O Order lê o header `X-Correlation-Id` (ou gera um, se faltar ou não for UUID),
devolve-o na resposta, coloca-o nos logs da requisição e no evento `OrderCreated`.

## Notification Service (`/api/notifications`)

| Método | Rota | Descrição |
|---|---|---|
| `GET` | `/api/notifications?count=20` | Notificações processadas por esta instância, mais recentes primeiro; `count` de 1 a 100 |

Fica fora do gateway: o front consulta direto no serviço (porta 5003). É uma consulta de demonstração;
o registro é em memória e se perde num restart, como na versão .NET.

```json
[ { "eventId": "edfa1f7f-...", "orderId": "066a85a4-...", "recipient": "ana@exemplo.com",
    "subject": "Pedido 066a85a4 confirmado", "totalAmount": 399.90,
    "correlationId": "11111111-...", "sentAt": "2026-12-20T04:23:21.453759Z" } ]
```

## Erros (ProblemDetails, RFC 9457)

| Situação | Status | Corpo |
|---|---|---|
| Payload inválido (formato) | 400 | `title: "One or more validation errors occurred."` e `errors` por campo, com as chaves em PascalCase (`Name`, `Price`) como no ASP.NET |
| JSON malformado | 400 | `errors` com o caminho do JSON (`$.price`) e `request` |
| Regra de negócio violada | 400 | `title: "Regra de negócio violada."`, mensagem em `detail` |
| Recurso inexistente | 404 | `title: "Not Found"` |
| Pedido recusado pelo catálogo | 422 | `title: "Pedido recusado."`, `errors` com a lista de motivos |
| Catalog indisponível, ao criar pedido | 503 | `title: "Catálogo indisponível."` |
| Erro inesperado | 500 | sem detalhes internos |

O `type` aponta para a seção da RFC 9110 de cada status, como no ASP.NET, e `traceId` traz o trace da
requisição no formato W3C (`00-<trace>-<span>-01`): com ele, o erro recebido pelo cliente é encontrado
no Tempo. Diferença conhecida: o Spring inclui `instance` (o caminho da requisição), campo opcional da
RFC que o front ignora.

## Health checks

| Endpoint | Resposta | Consulta |
|---|---|---|
| `/health/live` | `Healthy` (200) | Nada: o processo responde |
| `/health/ready` | `Healthy` (200); `Degraded` ou `Unhealthy` (503) | Dependências essenciais: Catalog e Order, PostgreSQL; Notification, RabbitMQ |
| `/health` | `Healthy` ou `Degraded` (200); `Unhealthy` (503) | Todos os indicadores; no Order, inclui os eventos parados no outbox há mais de 30 s (Degraded) |
| `/actuator/health/liveness` e `/actuator/health/readiness` | JSON do Actuator | Os mesmos grupos |

O corpo em texto puro é o formato do ASP.NET, que o painel de integrações do front lê. Como no ASP.NET,
a resposta é sempre texto, qualquer que seja o `Accept`: o front pede `application/json` também aqui.
