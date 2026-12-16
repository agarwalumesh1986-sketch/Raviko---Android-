package com.raviko.api;

import org.junit.jupiter.api.Test;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class GroupChatManagementTest {
 @Autowired MockMvc mvc;
 private record Account(String token,long id){}
 private Account register(String label) throws Exception {
  String email=label+"-"+System.nanoTime()+"@example.com";
  String response=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
    .content("{\"name\":\""+label+"\",\"email\":\""+email+"\",\"password\":\"StrongPass123\"}"))
    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  JSONObject json=new JSONObject(response);
  return new Account(json.getString("token"),json.getJSONObject("user").getLong("id"));
 }
 @Test void creatorCanRenameAddListAndRemoveGroupMembers() throws Exception {
  Account owner=register("group-owner"),one=register("group-one"),two=register("group-two"),three=register("group-three");
  String created=mvc.perform(post("/api/chats").header("Authorization","Bearer "+owner.token())
    .contentType(MediaType.APPLICATION_JSON).content("{\"memberIds\":["+one.id()+","+two.id()+"],\"title\":\"Study group\"}"))
    .andExpect(status().isCreated()).andExpect(jsonPath("$.type").value("group"))
    .andReturn().getResponse().getContentAsString();
  String chatId=new JSONObject(created).getLong("id")+"";
  mvc.perform(patch("/api/chats/"+chatId+"/title").header("Authorization","Bearer "+owner.token())
    .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Agra Friends\"}"))
    .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Agra Friends"));
  mvc.perform(post("/api/chats/"+chatId+"/members").header("Authorization","Bearer "+owner.token())
    .contentType(MediaType.APPLICATION_JSON).content("{\"memberIds\":["+three.id()+"]}"))
    .andExpect(status().isCreated()).andExpect(jsonPath("$.added").value(1));
  mvc.perform(get("/api/chats/"+chatId+"/members").header("Authorization","Bearer "+one.token()))
    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(4));
  mvc.perform(delete("/api/chats/"+chatId+"/members/"+one.id()).header("Authorization","Bearer "+owner.token()))
    .andExpect(status().isOk()).andExpect(jsonPath("$.removed").value(true));
  mvc.perform(post("/api/chats/"+chatId+"/leave").header("Authorization","Bearer "+two.token()))
    .andExpect(status().isOk()).andExpect(jsonPath("$.left").value(true));
 }
}
