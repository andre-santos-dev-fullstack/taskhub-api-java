package com.microcommerce.catalog.presentation;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.microcommerce.catalog.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** API real sobre PostgreSQL: rotas, validação, ProblemDetails e persistência. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProductsApiIntegrationTest {

    private static final String PROBLEM_JSON = "application/problem+json";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from products");
    }

    @Test
    void createReturns201WithLocationAndPersists() throws Exception {
        var result = mvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Teclado mecânico","description":"ABNT2","price":349.90,"stockQuantity":10}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("http://localhost/api/products/")))
                .andExpect(jsonPath("$.name").value("Teclado mecânico"))
                .andExpect(jsonPath("$.description").value("ABNT2"))
                .andExpect(jsonPath("$.price").value(349.90))
                .andExpect(jsonPath("$.stockQuantity").value(10))
                .andExpect(jsonPath("$.createdAt", endsWith("Z")))
                .andExpect(jsonPath("$.updatedAt").value(nullValue()))
                .andReturn();

        String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");

        mvc.perform(get("/api/products/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Teclado mecânico"));
    }

    @Test
    void invalidPayloadReturnsValidationProblemWithPascalCaseFields() throws Exception {
        mvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"  ","price":0,"stockQuantity":-1}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://tools.ietf.org/html/rfc9110#section-15.5.1"))
                .andExpect(jsonPath("$.title").value("One or more validation errors occurred."))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.Name[0]").value("The Name field is required."))
                .andExpect(jsonPath("$.errors.Price[0]").value("The field Price must be between 0.01 and 1000000000."))
                .andExpect(jsonPath("$.errors.StockQuantity[0]")
                        .value("The field StockQuantity must be between 0 and 2147483647."));
    }

    @Test
    void malformedJsonPointsToTheField() throws Exception {
        mvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Teclado","price":"caro","stockQuantity":1}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors['$.price']").exists())
                .andExpect(jsonPath("$.errors.request[0]").value("The request field is required."));
    }

    @Test
    void listIsOrderedByNameAndPaginated() throws Exception {
        for (var name : new String[] {"Mouse", "Cabo", "Teclado"}) {
            createProduct(name, 5);
        }

        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains("Cabo", "Mouse", "Teclado")));

        mvc.perform(get("/api/products").param("page", "2").param("pageSize", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Teclado"));
    }

    @Test
    void unknownProductReturns404Problem() throws Exception {
        mvc.perform(get("/api/products/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Not Found"))
                .andExpect(jsonPath("$.type").value("https://tools.ietf.org/html/rfc9110#section-15.5.5"));
    }

    /** Como a restrição {id:guid} do .NET: um id que não é UUID não casa com a rota. */
    @Test
    void nonUuidIdReturns404() throws Exception {
        mvc.perform(get("/api/products/abc")).andExpect(status().isNotFound());
    }

    @Test
    void updateChangesDetailsButNotStock() throws Exception {
        var id = createProduct("Teclado", 7);

        mvc.perform(put("/api/products/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Teclado sem fio","description":null,"price":199.00}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Teclado sem fio"))
                .andExpect(jsonPath("$.price").value(199.00))
                .andExpect(jsonPath("$.stockQuantity").value(7))
                .andExpect(jsonPath("$.updatedAt", endsWith("Z")));

        mvc.perform(put("/api/products/{id}", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"X","price":1}
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteReturns204ThenNotFound() throws Exception {
        var id = createProduct("Teclado", 1);

        mvc.perform(delete("/api/products/{id}", id)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/products/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/products/{id}", id)).andExpect(status().isNotFound());
    }

    @Test
    void availabilityComparesStock() throws Exception {
        var id = createProduct("Teclado", 3);

        mvc.perform(get("/api/products/{id}/availability", id).param("quantity", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(id))
                .andExpect(jsonPath("$.requestedQuantity").value(3))
                .andExpect(jsonPath("$.availableQuantity").value(3))
                .andExpect(jsonPath("$.isAvailable").value(true));

        mvc.perform(get("/api/products/{id}/availability", id).param("quantity", "4"))
                .andExpect(jsonPath("$.isAvailable").value(false));

        // Sem quantity, vale 1.
        mvc.perform(get("/api/products/{id}/availability", id))
                .andExpect(jsonPath("$.requestedQuantity").value(1));
    }

    @Test
    void availabilityRejectsNonPositiveQuantityAfterCheckingTheProduct() throws Exception {
        var id = createProduct("Teclado", 3);

        mvc.perform(get("/api/products/{id}/availability", id).param("quantity", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Regra de negócio violada."))
                .andExpect(jsonPath("$.detail").value("A quantidade solicitada deve ser maior que zero."));

        mvc.perform(get("/api/products/{id}/availability", UUID.randomUUID()).param("quantity", "0"))
                .andExpect(status().isNotFound());
    }

    @Test
    void stockIsReplacedAndCannotBeNegative() throws Exception {
        var id = createProduct("Teclado", 3);

        mvc.perform(put("/api/products/{id}/stock", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":12}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockQuantity").value(12));

        mvc.perform(put("/api/products/{id}/stock", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.Quantity[0]").value("The field Quantity must be between 0 and 2147483647."));
    }

    private String createProduct(String name, int stock) throws Exception {
        var body = mvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\",\"price\":10.00,\"stockQuantity\":%d}".formatted(name, stock)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }
}
