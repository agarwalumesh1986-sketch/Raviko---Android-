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
class WatchTimeFlowTest {
    @Autowired MockMvc mvc;

    private String register(String label) throws Exception {
        String email = label + "-" + System.nanoTime() + "@example.com";
        String response = mvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Watch Test\",\"email\":\"" + email + "\",\"password\":\"StrongPass123\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");
    }

    @Test
    void watchSessionUsesServerMeasuredElapsedTimeAndCanBeStopped() throws Exception {
        String creatorToken = register("watch-creator");
        String viewerToken = register("watch-viewer");
        String post = mvc.perform(post("/api/posts").header("Authorization", "Bearer " + creatorToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Watch timing test\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String postId = post.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*", "$1");

        String started = mvc.perform(post("/api/posts/{postId}/watch/start", postId)
                .header("Authorization", "Bearer " + viewerToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.heartbeatSeconds").value(10))
            .andReturn().getResponse().getContentAsString();
        String sessionId = started.replaceAll("(?s).*?\\\"sessionId\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");

        Thread.sleep(6000);
        mvc.perform(post("/api/posts/{postId}/watch/heartbeat", postId)
                .header("Authorization", "Bearer " + viewerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\":\"" + sessionId + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.serverTimed").value(true))
            .andExpect(jsonPath("$.acceptedSeconds").isNumber());

        mvc.perform(post("/api/posts/{postId}/watch/stop", postId)
                .header("Authorization", "Bearer " + viewerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\":\"" + sessionId + "\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.stopped").value(true));
    }

    @Test
    void ownPostWatchTimeIsRejected() throws Exception {
        String token = register("watch-owner");
        String post = mvc.perform(post("/api/posts").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Owner watch test\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String postId = post.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*", "$1");
        mvc.perform(post("/api/posts/{postId}/watch/start", postId)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isForbidden());
    }
}
