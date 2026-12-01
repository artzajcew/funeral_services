package ru.memory.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import ru.memory.backend.domain.Order;
import ru.memory.backend.util.PasswordUtils;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class BackendApplicationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void contextAndDatabaseAreHealthy() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(header().exists("X-Correlation-ID"));
    }

    @Test
    void priorityUsesUrgencyAndTotalCost() {
        Order order = new Order();
        assertEquals("NORMAL", order.getPriority());
        order.setTotalCost(Order.HIGH_PRIORITY_COST.subtract(new BigDecimal("0.01")));
        assertEquals("NORMAL", order.getPriority());
        order.setTotalCost(Order.HIGH_PRIORITY_COST);
        assertEquals("HIGH", order.getPriority());
        order.setUrgent(true);
        assertEquals("URGENT", order.getPriority());
    }

    @Test
    void newPasswordsUseBcryptAndRespectItsByteLimit() {
        String digest = PasswordUtils.hashNewPassword("новый-password");
        assertTrue(digest.startsWith("$2"));
        assertTrue(PasswordUtils.verify("новый-password", digest));
        assertFalse(PasswordUtils.verify("другой-password", digest));
        assertThrows(ru.memory.backend.error.ApiError.class,
                () -> PasswordUtils.hashNewPassword("я".repeat(37)));
    }

    @Test
    void refreshRotatesTokenAndLogoutRevokesItsReplacement() throws Exception {
        JsonNode session = login("petrov", "123456");
        assertEquals(900, session.path("expiresIn").asInt());
        String original = session.path("refreshToken").asText();
        JsonNode refreshed = json.readTree(mvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", original))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String replacement = refreshed.path("refreshToken").asText();
        assertNotEquals(original, replacement);
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", original))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", replacement))))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", replacement))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void filtersUuidVersionAndArchiveWorkTogether() throws Exception {
        String bearer = "Bearer " + login("admin", "admin123").path("token").asText();
        JsonNode created = json.readTree(mvc.perform(post("/api/orders").header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":1,"items":[{"serviceId":1,"quantity":1}],
                                 "description":"Проверка поиска","urgent":true,"tags":["проверка"]}
                                """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.priority").value("URGENT"))
                .andReturn().getResponse().getContentAsString());
        String uuid = created.path("uuid").asText();
        long version = created.path("version").asLong();
        String path = "/api/orders/" + uuid;
        mvc.perform(get("/api/orders").header("Authorization", bearer)
                        .param("urgent", "true").param("tag", "проверка").param("serviceId", "1")
                        .param("priority", "URGENT").param("search", "Проверка"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].uuid").value(uuid));
        mvc.perform(put(path).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("version", version, "description", "Изменено"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value((int) version + 1));
        mvc.perform(put(path).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("version", version, "description", "Конфликт"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").isString());
        mvc.perform(delete(path).header("Authorization", bearer)).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));
        mvc.perform(post(path + "/restore").header("Authorization", bearer)).andExpect(status().isOk());
        mvc.perform(delete(path + "/permanent").header("Authorization", bearer)).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization", bearer)).andExpect(status().isNotFound());
    }

    private JsonNode login(String login, String password) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("login", login, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
}
