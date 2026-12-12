package com.raviko.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDateTime;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class WatchTimeFlowTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;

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
    void qualifiedViewsAreDeduplicatedPerPostPerDay() throws Exception {
        String creatorToken = register("qualified-creator");
        String viewerToken = register("qualified-viewer");
        String post = mvc.perform(post("/api/posts").header("Authorization", "Bearer " + creatorToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Qualified view test\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String postId = post.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*", "$1");

        for (int i = 0; i < 2; i++) {
            String started = mvc.perform(post("/api/posts/{postId}/watch/start", postId)
                    .header("Authorization", "Bearer " + viewerToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String sessionId = started.replaceAll("(?s).*?\\\"sessionId\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");
            db.update("UPDATE post_watch_sessions SET watched_seconds=29,last_heartbeat_at=? WHERE session_id=?",
                LocalDateTime.now().minusSeconds(6), sessionId);
            mvc.perform(post("/api/posts/{postId}/watch/heartbeat", postId)
                    .header("Authorization", "Bearer " + viewerToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"sessionId\":\"" + sessionId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qualified").value(true))
                .andExpect(jsonPath("$.newlyQualifiedDailyView").value(i == 0));
        }
        Integer count = db.queryForObject("SELECT COUNT(*) FROM post_daily_qualified_views WHERE post_id=?",
            Integer.class, Long.parseLong(postId));
        org.junit.jupiter.api.Assertions.assertEquals(1, count);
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
