package com.raviko.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class StoryFlowTest {
    @Autowired MockMvc mvc;

    private String register(String email) throws Exception {
        String response = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Story Tester\",\"email\":\""+email+"\",\"password\":\"StrongPass123\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");
    }

    @Test void ownerCanPublishViewAndDeletePhotoStory() throws Exception {
        String token = register("story-" + System.nanoTime() + "@example.com");
        MockMultipartFile image = new MockMultipartFile("file", "story.png", "image/png",
                new byte[]{(byte)137,80,78,71,13,10,26,10});
        String uploaded = mvc.perform(multipart("/api/media").file(image)
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String mediaId = uploaded.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*", "$1");

        String created = mvc.perform(post("/api/stories").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"mediaId\":\""+mediaId+"\",\"caption\":\"First RAVIKO story\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.expiresInHours").value(876000))
                .andReturn().getResponse().getContentAsString();
        String storyId = created.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*", "$1");

        mvc.perform(get("/api/stories").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(content().string(containsString(mediaId)))
                .andExpect(content().string(containsString("First RAVIKO story")));

        mvc.perform(get("/api/media/{id}", mediaId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));

        mvc.perform(delete("/api/stories/{id}", storyId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(true));
    }
}
