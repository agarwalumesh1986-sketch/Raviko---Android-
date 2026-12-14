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
class StoriesFlowTest {
 @Autowired MockMvc mvc;
 private String register(String email) throws Exception {
  String response=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
   .content("{\"name\":\"Story Tester\",\"email\":\""+email+"\",\"password\":\"StrongPass123\"}"))
   .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  return response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*","$1");
 }
 @Test void textStoryIsVisibleInFeedAndCanBeDeletedByOwner() throws Exception {
  String token=register("story-"+System.nanoTime()+"@example.com");
  String created=mvc.perform(post("/api/stories").header("Authorization","Bearer "+token)
   .contentType(MediaType.APPLICATION_JSON).content("{\"caption\":\"Hello RAVIKO\",\"visibility\":\"public\"}"))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.caption").value("Hello RAVIKO"))
   .andReturn().getResponse().getContentAsString();
  String id=created.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*","$1");
  mvc.perform(get("/api/stories").header("Authorization","Bearer "+token))
   .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Hello RAVIKO")));
  mvc.perform(delete("/api/stories/{id}",id).header("Authorization","Bearer "+token))
   .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(true));
 }
 @Test void privateStoryIsNotVisibleToAnotherMember() throws Exception {
  String owner=register("story-owner-"+System.nanoTime()+"@example.com");
  String viewer=register("story-viewer-"+System.nanoTime()+"@example.com");
  mvc.perform(post("/api/stories").header("Authorization","Bearer "+owner)
   .contentType(MediaType.APPLICATION_JSON).content("{\"caption\":\"Private note\",\"visibility\":\"private\"}"))
   .andExpect(status().isCreated());
  mvc.perform(get("/api/stories").header("Authorization","Bearer "+viewer))
   .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Private note"))));
 }
}
