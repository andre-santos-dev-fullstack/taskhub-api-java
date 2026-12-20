# Endpoints

Os contratos são os mesmos da versão .NET: mesmas rotas, mesmo JSON (camelCase, datas ISO 8601 em
UTC) e mesmos status. O front do MicroCommerce funciona com qualquer uma das duas implementações.

Swagger de cada serviço em `/swagger` (ex.: http://localhost:5001/swagger).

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

## Erros (ProblemDetails, RFC 9457)

| Situação | Status | Corpo |
|---|---|---|
| Payload inválido (formato) | 400 | `title: "One or more validation errors occurred."` e `errors` por campo, com as chaves em PascalCase (`Name`, `Price`) como no ASP.NET |
| JSON malformado | 400 | `errors` com o caminho do JSON (`$.price`) e `request` |
| Regra de negócio violada | 400 | `title: "Regra de negócio violada."`, mensagem em `detail` |
| Recurso inexistente | 404 | `title: "Not Found"` |
| Erro inesperado | 500 | sem detalhes internos |

O `type` aponta para a seção da RFC 9110 de cada status, como no ASP.NET. Diferença conhecida: o
Spring inclui `instance` (o caminho da requisição), campo opcional da RFC que o front ignora.

## Health checks

| Endpoint | Resposta | Consulta |
|---|---|---|
| `/health/live` | `Healthy` (200) | Nada: o processo responde |
| `/health/ready` | `Healthy` (200) ou `Unhealthy` (503) | Dependências essenciais (Catalog: PostgreSQL) |
| `/health` | `Healthy` (200) ou `Unhealthy` (503) | Todos os indicadores |
| `/actuator/health/liveness` e `/actuator/health/readiness` | JSON do Actuator | Os mesmos grupos |

O corpo em texto puro é o formato do ASP.NET, que o painel de integrações do front lê.
