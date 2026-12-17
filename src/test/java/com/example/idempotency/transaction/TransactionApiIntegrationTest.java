package com.example.idempotency.transaction;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class TransactionApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void exposesOutcomeCountersThroughActuatorMetrics() throws Exception {
        String[] metricNames = {
                "transactions.created",
                "transactions.replayed",
                "transactions.conflicted"
        };
        double[] initialCounts = new double[metricNames.length];
        for (int i = 0; i < metricNames.length; i++) {
            MvcResult metric = mockMvc.perform(get("/actuator/metrics/" + metricNames[i]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value(metricNames[i]))
                    .andExpect(jsonPath("$.availableTags").isEmpty())
                    .andReturn();
            initialCounts[i] = ((Number) JsonPath.read(
                    metric.getResponse().getContentAsString(),
                    "$.measurements[0].value")).doubleValue();
        }

        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 12.50, \"currency\": \"USD\", \"description\": \"Order 42\"}";
        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"amount\": 18.00, \"currency\": \"USD\", \"description\": \"Order 42\"}"))
                .andExpect(status().isConflict());

        for (int i = 0; i < metricNames.length; i++) {
            mockMvc.perform(get("/actuator/metrics/" + metricNames[i]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value(metricNames[i]))
                    .andExpect(jsonPath("$.measurements[0].value").value(initialCounts[i] + 1.0));
        }

        // Querying the metrics endpoint must not itself affect transaction outcome counters.
        for (int i = 0; i < metricNames.length; i++) {
            mockMvc.perform(get("/actuator/metrics/" + metricNames[i]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.measurements[0].value").value(initialCounts[i] + 1.0));
        }
    }

    @Test
    void invalidRequestsDoNotIncrementOutcomeCounters() throws Exception {
        String[] metricNames = {
                "transactions.created",
                "transactions.replayed",
                "transactions.conflicted"
        };
        double[] initialCounts = new double[metricNames.length];
        for (int i = 0; i < metricNames.length; i++) {
            initialCounts[i] = metricCount(metricNames[i]);
        }

        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content("{\"amount\": 0, \"currency\": \"USD\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", "")
                        .contentType("application/json")
                        .content("{\"amount\": 12.50, \"currency\": \"USD\"}"))
                .andExpect(status().isBadRequest());

        for (int i = 0; i < metricNames.length; i++) {
            org.junit.jupiter.api.Assertions.assertEquals(initialCounts[i], metricCount(metricNames[i]));
        }
    }

    @Test
    void doesNotExposeUnrelatedActuatorEndpoints() throws Exception {
        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/actuator/beans"))
                .andExpect(status().isNotFound());
    }

    private double metricCount(String metricName) throws Exception {
        MvcResult metric = mockMvc.perform(get("/actuator/metrics/" + metricName))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(metricName))
                .andReturn();
        return ((Number) JsonPath.read(
                metric.getResponse().getContentAsString(),
                "$.measurements[0].value")).doubleValue();
    }

    @Test
    void reportsHealthAndReadiness() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void replaysTheOriginalTransactionForSameKeyAndRequest() throws Exception {
        String key = UUID.randomUUID().toString();
        String firstBody = """
                {"amount": 12.5, "currency": "USD", "description": "Order 42"}
                """;
        String replayBody = """
                {"amount": 12.50, "currency": "USD", "description": "Order 42"}
                """;

        MvcResult initialResponse = mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(firstBody))
                .andExpect(status().isCreated())
                .andReturn();

        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(replayBody))
                .andExpect(status().isOk())
                .andExpect(result -> org.junit.jupiter.api.Assertions.assertEquals(
                        initialResponse.getResponse().getContentAsString(),
                        result.getResponse().getContentAsString()));
    }

    @Test
    void rejectsReusingKeyWithDifferentRequest() throws Exception {
        String key = UUID.randomUUID().toString();

        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"amount\": 12.50, \"currency\": \"USD\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"amount\": 18.00, \"currency\": \"USD\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(
                        "Idempotency key has already been used with a different request"));
    }

    @Test
    void rejectsInvalidTransactionInput() throws Exception {
        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content("{\"amount\": 0, \"currency\": \"USD\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/transactions")
                        .header("Idempotency-Key", "")
                        .contentType("application/json")
                        .content("{\"amount\": 12.50, \"currency\": \"USD\"}"))
                .andExpect(status().isBadRequest());
    }
}
