package com.raviko.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AdminModerationTest {
    @Autowired MockMvc mvc;

    @Test
    void adminRoutesStayDisabledWhenNoAdminEmailIsConfigured() throws Exception {
        String email = "admin-disabled-" + System.nanoTime() + "@example.com";
        String response = mvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Admin Test\",\"email\":\"" + email + "\",\"password\":\"StrongPass123\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String token = response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");

        mvc.perform(get("/api/admin/reports").header("Authorization", "Bearer " + token))
            .andExpect(status().isForbidden());
    }
}
