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
class CallSignallingTest {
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
 @Test void usersCanExchangeWebRtcSignalsAndEndVideoCall() throws Exception {
  Account caller=register("call-caller"),callee=register("call-callee"),outsider=register("call-outsider");
  String started=mvc.perform(post("/api/calls").header("Authorization","Bearer "+caller.token())
    .contentType(MediaType.APPLICATION_JSON).content("{\"targetUserId\":"+callee.id()+",\"mediaType\":\"video\"}"))
    .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ringing"))
    .andReturn().getResponse().getContentAsString();
  String id=new JSONObject(started).getLong("id")+"";
  mvc.perform(get("/api/calls/incoming").header("Authorization","Bearer "+callee.token()))
    .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(Long.parseLong(id)));
  mvc.perform(post("/api/calls/"+id+"/accept").header("Authorization","Bearer "+callee.token()))
    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("accepted"));
  mvc.perform(post("/api/calls/"+id+"/signals").header("Authorization","Bearer "+caller.token())
    .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"offer\",\"payload\":\"sdp-offer\"}"))
    .andExpect(status().isCreated());
  mvc.perform(get("/api/calls/"+id+"/signals").header("Authorization","Bearer "+callee.token()))
    .andExpect(status().isOk()).andExpect(jsonPath("$[0].type").value("offer"))
    .andExpect(jsonPath("$[0].payload").value("sdp-offer"));
  mvc.perform(post("/api/calls/"+id+"/signals").header("Authorization","Bearer "+callee.token())
    .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"answer\",\"payload\":\"sdp-answer\"}"))
    .andExpect(status().isCreated());
  mvc.perform(post("/api/calls/"+id+"/signals").header("Authorization","Bearer "+outsider.token())
    .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"ice\",\"payload\":\"candidate\"}"))
    .andExpect(status().isNotFound());
  mvc.perform(post("/api/calls/"+id+"/end").header("Authorization","Bearer "+caller.token()))
    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ended"));
 }
}
