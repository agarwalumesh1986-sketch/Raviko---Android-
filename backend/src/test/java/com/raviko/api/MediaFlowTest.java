package com.raviko.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class MediaFlowTest {
 @Autowired MockMvc mvc;

 private String registerAndGetToken(String email) throws Exception {
  String response=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
    .content("{\"name\":\"Media Tester\",\"email\":\""+email+"\",\"password\":\"StrongPass123\"}"))
    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  return response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*","$1");
 }

 @Test void uploadedMediaCanBeAttachedToFeedPostAndDownloadedByOwner() throws Exception {
  String token=registerAndGetToken("media-"+System.nanoTime()+"@example.com");
  MockMultipartFile image=new MockMultipartFile("file","sample.png","image/png",new byte[]{(byte)137,80,78,71,13,10,26,10});
  String upload=mvc.perform(multipart("/api/media").file(image).header("Authorization","Bearer "+token))
    .andExpect(status().isCreated()).andExpect(jsonPath("$.id").isNotEmpty())
    .andReturn().getResponse().getContentAsString();
  String mediaId=upload.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*","$1");

  String post=mvc.perform(post("/api/posts").header("Authorization","Bearer "+token)
    .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Photo post\",\"mediaId\":\""+mediaId+"\"}"))
    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  String postId=post.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*","$1");

  mvc.perform(get("/api/posts").header("Authorization","Bearer "+token))
    .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString(mediaId)))
    .andExpect(content().string(org.hamcrest.Matchers.containsString("image/png")));

  mvc.perform(get("/api/media/{id}",mediaId).header("Authorization","Bearer "+token))
    .andExpect(status().isOk()).andExpect(content().contentType("image/png"));

  mvc.perform(delete("/api/posts/{postId}",postId).header("Authorization","Bearer "+token))
    .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(true));
 }
}
