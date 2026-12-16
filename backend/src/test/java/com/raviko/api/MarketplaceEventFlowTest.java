package com.raviko.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class MarketplaceEventFlowTest {
    @Autowired MockMvc mvc;
    private String token(String email) throws Exception {
        String response=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Feature Tester\",\"email\":\""+email+"\",\"password\":\"StrongPass123\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return response.replaceAll("(?s).*?\\\"token\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".*","$1");
    }
    @Test void marketplaceListingAndBuyerInterestWork() throws Exception {
        String seller=token("seller-"+System.nanoTime()+"@example.com");
        String buyer=token("buyer-"+System.nanoTime()+"@example.com");
        String created=mvc.perform(post("/api/marketplace/listings").header("Authorization","Bearer "+seller)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"Used bicycle\",\"description\":\"Good condition\",\"priceMinor\":450000,\"category\":\"sports\",\"city\":\"Agra\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id=created.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*","$1");
        mvc.perform(get("/api/marketplace/listings?q=bicycle&city=Agra").header("Authorization","Bearer "+buyer))
            .andExpect(status().isOk()).andExpect(content().string(containsString("Used bicycle")));
        mvc.perform(post("/api/marketplace/listings/"+id+"/interest").header("Authorization","Bearer "+buyer)
            .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"Is this available?\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.sent").value(true));
        mvc.perform(get("/api/marketplace/listings/"+id+"/interests").header("Authorization","Bearer "+seller))
            .andExpect(status().isOk()).andExpect(content().string(containsString("Is this available?")));
        mvc.perform(patch("/api/marketplace/listings/"+id+"/status").header("Authorization","Bearer "+seller)
            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"sold\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("sold"));
    }
    @Test void eventsCanBeCreatedDiscoveredAndRsvped() throws Exception {
        String host=token("host-"+System.nanoTime()+"@example.com");
        String guest=token("guest-"+System.nanoTime()+"@example.com");
        String created=mvc.perform(post("/api/events").header("Authorization","Bearer "+host)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"Agra Creator Meetup\",\"description\":\"Community gathering\",\"venue\":\"Community Hall\",\"city\":\"Agra\",\"startsAt\":\"2099-05-10T10:00:00\",\"endsAt\":\"2099-05-10T12:00:00\",\"visibility\":\"public\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id=created.replaceAll("(?s).*?\\\"id\\\"\\s*:\\s*(\\d+).*","$1");
        mvc.perform(get("/api/events?city=Agra").header("Authorization","Bearer "+guest))
            .andExpect(status().isOk()).andExpect(content().string(containsString("Agra Creator Meetup")));
        mvc.perform(put("/api/events/"+id+"/rsvp").header("Authorization","Bearer "+guest)
            .contentType(MediaType.APPLICATION_JSON).content("{\"response\":\"interested\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.response").value("interested"));
        mvc.perform(delete("/api/events/"+id).header("Authorization","Bearer "+host))
            .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(true));
    }
}
