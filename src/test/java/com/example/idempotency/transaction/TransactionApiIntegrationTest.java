package com.example.idempotency.transaction;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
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
