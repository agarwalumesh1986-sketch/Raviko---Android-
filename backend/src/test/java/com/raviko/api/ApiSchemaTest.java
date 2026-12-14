package com.raviko.api;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class ApiSchemaTest {
 @Autowired JdbcTemplate db;
 @Test void allCoreTablesAreInitialized() {
  for(String table:new String[]{"USERS","SESSIONS","POSTS","POST_REACTIONS","COMMENTS","POST_REPORTS","FOLLOWS","FRIEND_REQUESTS","BLOCKS","CONVERSATIONS","CONVERSATION_MEMBERS","MESSAGES","USER_PROFILES","PROFILE_SETTINGS","NOTIFICATIONS","USER_INTERESTS","POST_TOPICS","COMMUNITIES","COMMUNITY_MEMBERS","COMMUNITY_POSTS","CREATOR_BADGES"}) {
   Integer count=db.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_NAME=?",Integer.class,table);
   assertThat(count).as("table "+table).isEqualTo(1);
  }
 }
}