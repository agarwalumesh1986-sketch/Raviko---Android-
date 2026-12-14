package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/stories")
public class StoriesController {
 private final JdbcTemplate db;
 public StoriesController(JdbcTemplate db) { this.db=db; }

 public record CreateStoryRequest(String mediaId,@Size(max=500) String caption,@Size(max=20) String visibility) {}

 private long me(HttpServletRequest req) {
  String h=req.getHeader("Authorization");
  if(h==null || !h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",
    (rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }

 @PostMapping
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> create(@Valid @RequestBody CreateStoryRequest body,HttpServletRequest req) {
  long uid=me(req);
  String mediaId=body.mediaId()==null?"":body.mediaId().trim();
  String caption=body.caption()==null?"":body.caption().trim();
  if(mediaId.isEmpty() && caption.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Add a photo, video, or caption");
  if(!mediaId.isEmpty()) {
   Integer owned=db.queryForObject("SELECT COUNT(*) FROM media_assets WHERE id=? AND user_id=?",Integer.class,mediaId,uid);
   if(owned==null || owned==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Story media must be uploaded by you");
  }
  String visibility=body.visibility()==null?"":body.visibility().trim().toLowerCase();
  if(visibility.isEmpty()) visibility=db.query("SELECT visibility FROM profile_settings WHERE user_id=?",
    (rs,n)->rs.getString(1),uid).stream().findFirst().orElse("public");
  if(!java.util.Set.of("public","followers","private").contains(visibility))
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Visibility must be public, followers, or private");
  db.update("INSERT INTO stories(user_id,media_id,caption,visibility,created_at,expires_at) VALUES(?,?,?,?,?,?)",
    uid,mediaId.isEmpty()?null:mediaId,caption,visibility,LocalDateTime.now(),LocalDateTime.now().plusHours(24));
  Long id=db.queryForObject("SELECT MAX(id) FROM stories WHERE user_id=?",Long.class,uid);
  return Map.of("id",id,"userId",uid,"mediaId",mediaId,"caption",caption,"visibility",visibility,"expiresAt",LocalDateTime.now().plusHours(24));
 }

 @GetMapping
 public List<Map<String,Object>> feed(HttpServletRequest req) {
  long uid=me(req);
  return db.queryForList("""
   SELECT s.id,s.user_id AS userId,u.name AS userName,s.media_id AS mediaId,
    ma.content_type AS contentType,s.caption,s.visibility,s.created_at AS createdAt,s.expires_at AS expiresAt
   FROM stories s JOIN users u ON u.id=s.user_id
   LEFT JOIN media_assets ma ON ma.id=s.media_id
   LEFT JOIN profile_settings ps ON ps.user_id=s.user_id
   WHERE (s.expires_at IS NULL OR s.expires_at>?)
    AND (s.user_id=? OR
      (s.visibility='public' AND COALESCE(ps.visibility,'public')='public') OR
      (s.visibility='followers' AND COALESCE(ps.visibility,'public')<>'private'
       AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=s.user_id)
       AND COALESCE(ps.visibility,'public')<>'followers' OR
       s.visibility='followers' AND COALESCE(ps.visibility,'public')='followers'
       AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=s.user_id)))
    AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=s.user_id) OR (b.blocker_id=s.user_id AND b.blocked_id=?))
   ORDER BY s.created_at DESC LIMIT 200
   """,LocalDateTime.now(),uid,uid,uid,uid,uid);
 }

 @GetMapping("/mine")
 public List<Map<String,Object>> mine(HttpServletRequest req) {
  long uid=me(req);
  return db.queryForList("SELECT s.id,s.user_id AS userId,s.media_id AS mediaId,ma.content_type AS contentType,s.caption,s.visibility,s.created_at AS createdAt,s.expires_at AS expiresAt FROM stories s LEFT JOIN media_assets ma ON ma.id=s.media_id WHERE s.user_id=? AND (s.expires_at IS NULL OR s.expires_at>?) ORDER BY s.created_at DESC",uid,LocalDateTime.now());
 }

 @DeleteMapping("/{id}")
 public Map<String,Object> delete(@PathVariable long id,HttpServletRequest req) {
  long uid=me(req);
  int count=db.update("DELETE FROM stories WHERE id=? AND user_id=?",id,uid);
  if(count==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Story not found");
  return Map.of("deleted",true,"id",id);
 }
}
