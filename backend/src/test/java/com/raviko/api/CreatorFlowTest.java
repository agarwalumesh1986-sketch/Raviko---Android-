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
class CreatorFlowTest {
    @Autowired MockMvc mvc;

    @Test
    void creatorDashboardRequiresLoginAndNeverClaimsLiveEarnings() throws Exception {
        mvc.perform(get("/api/creator/dashboard"))
            .andExpect(status().isUnauthorized());

        String email = "creator-" + System.nanoTime() + "@example.com";
        String response = mvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Creator Test\",\"email\":\"" + email + "\",\"password\":\"StrongPass123\"}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String token = response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");

        mvc.perform(get("/api/creator/dashboard").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.creatorMode").value(false))
            .andExpect(jsonPath("$.monetizationStatus").value("not_launched"))
            .andExpect(jsonPath("$.earnings.live").value(false))
            .andExpect(jsonPath("$.contentViewsAvailable").value(false));

        mvc.perform(post("/api/creator/enable").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.creatorMode").value(true))
            .andExpect(jsonPath("$.monetizationStatus").value("not_launched"));

        mvc.perform(get("/api/creator/dashboard").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.creatorMode").value(true))
            .andExpect(jsonPath("$.earnings.live").value(false));
        String post = mvc.perform(post("/api/posts").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"View tracking test\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String postId = post.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*", "$1");
        String viewerEmail = "viewer-" + System.nanoTime() + "@example.com";
        String viewer = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Viewer Test\",\"email\":\"" + viewerEmail + "\",\"password\":\"StrongPass123\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String viewerToken = viewer.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");
        mvc.perform(post("/api/posts/{postId}/view", postId).header("Authorization", "Bearer " + viewerToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.counted").value(true));
        mvc.perform(post("/api/posts/{postId}/view", postId).header("Authorization", "Bearer " + viewerToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.counted").value(false));
        mvc.perform(get("/api/creator/dashboard").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.metrics.uniqueViews").value(1));
    }
}
