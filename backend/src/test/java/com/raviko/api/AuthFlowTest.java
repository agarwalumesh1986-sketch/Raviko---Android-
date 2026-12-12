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
class AuthFlowTest {
 @Autowired MockMvc mvc;
 @Test void registerProfileAndLogoutFlow() throws Exception {
  String email="raviko-test-"+System.nanoTime()+"@example.com";
  String response=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
    .content("{\"name\":\"Raviko Test\",\"email\":\""+email+"\",\"password\":\"StrongPass123\"}"))
    .andExpect(status().isCreated()).andExpect(jsonPath("$.token").isNotEmpty()).andReturn().getResponse().getContentAsString();
  String token=response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*","$1");
  mvc.perform(get("/api/profile").header("Authorization","Bearer "+token))
    .andExpect(status().isOk()).andExpect(jsonPath("$.NAME").value("Raviko Test"));
  mvc.perform(post("/api/auth/logout").header("Authorization","Bearer "+token))
    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("logged_out"));
  mvc.perform(get("/api/profile").header("Authorization","Bearer "+token))
    .andExpect(status().isUnauthorized());
 }

 @Test void privateProfileBlocksOtherMembersFromProfileAndPostComments() throws Exception {
  String suffix=Long.toString(System.nanoTime());
  String ownerResponse=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
    .content("{\"name\":\"Owner\",\"email\":\"owner-"+suffix+"@example.com\",\"password\":\"StrongPass123\"}"))
    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  String viewerResponse=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
    .content("{\"name\":\"Viewer\",\"email\":\"viewer-"+suffix+"@example.com\",\"password\":\"StrongPass123\"}"))
    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  String ownerToken=ownerResponse.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*","$1");
  String viewerToken=viewerResponse.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*","$1");
  String ownerId=ownerResponse.replaceAll("(?s).*?\\\"user\\\"\\s*:\\s*\\{[^}]*?\\\"id\\\"\\s*:\\s*(\\d+).*","$1");
  String postResponse=mvc.perform(post("/api/posts").header("Authorization","Bearer "+ownerToken)
    .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Private test post\"}"))
    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  String postId=postResponse.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*","$1");
  mvc.perform(patch("/api/profile").header("Authorization","Bearer "+ownerToken)
    .contentType(MediaType.APPLICATION_JSON).content("{\"visibility\":\"private\"}"))
    .andExpect(status().isOk());
  mvc.perform(get("/api/profile/{userId}",ownerId).header("Authorization","Bearer "+viewerToken))
    .andExpect(status().isForbidden());
  mvc.perform(get("/api/posts/{postId}/comments",postId).header("Authorization","Bearer "+viewerToken))
    .andExpect(status().isForbidden());
  mvc.perform(post("/api/posts/{postId}/comments",postId).header("Authorization","Bearer "+viewerToken)
    .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Not allowed\"}"))
    .andExpect(status().isForbidden());
 }

}
