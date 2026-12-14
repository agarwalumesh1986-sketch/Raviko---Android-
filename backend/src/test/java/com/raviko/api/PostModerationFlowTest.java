package com.raviko.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class PostModerationFlowTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;

    private String register(String label) throws Exception {
        String email = label + "-" + System.nanoTime() + "@example.com";
        String response = mvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Moderation Test\",\"email\":\"" + email + "\",\"password\":\"StrongPass123\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");
    }

    private String createPost(String token) throws Exception {
        String response = mvc.perform(post("/api/posts").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Moderation test post\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return response.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*", "$1");
    }

    @Test
    void postSearchReturnsMatchingVisiblePosts() throws Exception {
        String owner = register("search-owner");
        String viewer = register("search-viewer");
        Long ownerId = db.queryForObject("SELECT user_id FROM sessions WHERE token_hash=?",
            Long.class, AuthController.hash(owner));
        db.update("INSERT INTO posts(user_id,body) VALUES(?,?)", ownerId, "Moderation test post");
        db.update("MERGE INTO profile_settings(user_id,visibility) KEY(user_id) VALUES(?,'public')", ownerId);
        mvc.perform(get("/api/posts/search").param("q", "Moderation test")
                .header("Authorization", "Bearer " + viewer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].body").value("Moderation test post"))
            .andExpect(jsonPath("$[0].name").value("Moderation Test"));
    }

    @Test
    void duplicateReportsAreStoredOnlyOncePerReporterAndPost() throws Exception {
        String owner = register("report-owner");
        String reporter = register("report-user");
        String postId = createPost(owner);
        for (String reason : new String[]{"Spam", "Repeated report"}) {
            mvc.perform(post("/api/posts/{postId}/report", postId)
                    .header("Authorization", "Bearer " + reporter)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("pending"));
        }
        Integer count = db.queryForObject("SELECT COUNT(*) FROM post_reports WHERE post_id=?",
            Integer.class, Long.parseLong(postId));
        assertEquals(1, count);
    }

    @Test
    void blockedListShowsOnlyMembersBlockedByCurrentUserAndUnblockRemovesThem() throws Exception {
        String owner = register("blocked-list-owner");
        String blocker = register("blocked-list-user");
        Long ownerId = db.queryForObject("SELECT user_id FROM sessions WHERE token_hash=?",
            Long.class, AuthController.hash(owner));

        mvc.perform(post("/api/users/{id}/block", ownerId)
                .header("Authorization", "Bearer " + blocker))
            .andExpect(status().isOk());

        mvc.perform(get("/api/users/blocked")
                .header("Authorization", "Bearer " + blocker))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(ownerId))
            .andExpect(jsonPath("$[0].name").value("Moderation Test"));

        mvc.perform(get("/api/users/blocked")
                .header("Authorization", "Bearer " + owner))
            .andExpect(status().isOk())
            .andExpect(content().json("[]"));

        mvc.perform(delete("/api/users/{id}/block", ownerId)
                .header("Authorization", "Bearer " + blocker))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.blocked").value(false));

        mvc.perform(get("/api/users/blocked")
                .header("Authorization", "Bearer " + blocker))
            .andExpect(status().isOk())
            .andExpect(content().json("[]"));
    }

    @Test
    void blockedMembersCannotViewOrReportEachOthersPosts() throws Exception {
        String owner = register("block-owner");
        String viewer = register("block-viewer");
        String postId = createPost(owner);
        Long ownerId = db.queryForObject("SELECT user_id FROM sessions WHERE token_hash=?",
            Long.class, AuthController.hash(owner));

        mvc.perform(post("/api/users/{id}/block", ownerId)
                .header("Authorization", "Bearer " + viewer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.blocked").value(true));

        mvc.perform(post("/api/posts/{postId}/view", postId)
                .header("Authorization", "Bearer " + viewer))
            .andExpect(status().isNotFound());

        mvc.perform(post("/api/posts/{postId}/report", postId)
                .header("Authorization", "Bearer " + viewer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Test report\"}"))
            .andExpect(status().isNotFound());

        Integer reports = db.queryForObject("SELECT COUNT(*) FROM post_reports WHERE post_id=?",
            Integer.class, Long.parseLong(postId));
        assertEquals(0, reports);
    }
}
