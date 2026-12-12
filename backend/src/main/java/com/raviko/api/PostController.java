package com.raviko.api;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/posts")
public class PostController {
 private final JdbcTemplate db;
 public PostController(JdbcTemplate db) { this.db=db; }
 public record CreatePost(@NotBlank @Size(max=5000) String body) {}
 public record CreateComment(@NotBlank @Size(max=2000) String body) {}
 private long userId(HttpServletRequest request) {
  String header=request.getHeader("Authorization");
  if(header==null || !header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  String token=header.substring(7).trim();
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(token),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 private void ensurePost(long postId) {
  Integer count=db.queryForObject("SELECT COUNT(*) FROM posts WHERE id=?",Integer.class,postId);
  if(count==null || count==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Post not found");
 }
 @PostMapping @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> create(@Valid @RequestBody CreatePost post,HttpServletRequest request) {
  long uid=userId(request);
  db.update("INSERT INTO posts(user_id,body) VALUES(?,?)",uid,post.body().trim());
  Long id=db.queryForObject("SELECT MAX(id) FROM posts WHERE user_id=?",Long.class,uid);
  return Map.of("id",id,"userId",uid,"body",post.body().trim(),"createdAt",LocalDateTime.now().toString());
 }
 @GetMapping
 public List<Map<String,Object>> feed(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
  int safePage=Math.max(0,Math.min(page,10000)), safeSize=Math.max(1,Math.min(size,50));
  return db.queryForList("SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt,(SELECT COUNT(*) FROM post_reactions r WHERE r.post_id=p.id) AS likeCount,(SELECT COUNT(*) FROM comments c WHERE c.post_id=p.id) AS commentCount FROM posts p JOIN users u ON u.id=p.user_id ORDER BY p.created_at DESC,p.id DESC LIMIT ? OFFSET ?",safeSize,safePage*safeSize);
 }
 public record UpdatePost(@jakarta.validation.constraints.NotBlank @Size(max=5000) String body) {}
 @PatchMapping("/{postId}")
 public Map<String,Object> updateOwnPost(@PathVariable long postId,@Valid @RequestBody UpdatePost req,HttpServletRequest request) {
  long uid=userId(request);
  Long owner=db.query("SELECT user_id FROM posts WHERE id=?",(rs,n)->rs.getLong(1),postId).stream().findFirst()
      .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Post not found"));
  if(owner!=uid) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"You can edit only your own post");
  String value=req.body().trim();
  db.update("UPDATE posts SET body=? WHERE id=?",value,postId);
  return Map.of("postId",postId,"body",value,"updated",true);
 }
 @DeleteMapping("/{postId}")
 public Map<String,Object> deleteOwnPost(@PathVariable long postId,HttpServletRequest request) {
  long uid=userId(request);
  Long owner=db.query("SELECT user_id FROM posts WHERE id=?",(rs,n)->rs.getLong(1),postId).stream().findFirst()
      .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Post not found"));
  if(owner!=uid) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"You can delete only your own post");
  db.update("DELETE FROM post_reports WHERE post_id=?",postId);
  db.update("DELETE FROM post_reactions WHERE post_id=?",postId);
  db.update("DELETE FROM comments WHERE post_id=?",postId);
  db.update("DELETE FROM posts WHERE id=?",postId);
  return Map.of("postId",postId,"deleted",true);
 }
 @PostMapping("/{postId}/report")
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> report(@PathVariable long postId,@RequestBody Map<String,String> body,HttpServletRequest request) {
  long uid=userId(request); ensurePost(postId);
  String reason=body.getOrDefault("reason","").trim();
  if(reason.isEmpty() || reason.length()>500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A report reason is required (max 500 characters)");
  Integer existing=db.queryForObject("SELECT COUNT(*) FROM post_reports WHERE post_id=? AND reporter_id=?",Integer.class,postId,uid);
  if(existing==null || existing==0) db.update("INSERT INTO post_reports(post_id,reporter_id,reason) VALUES(?,?,?)",postId,uid,reason);
  return Map.of("postId",postId,"status","pending");
 }
 @PostMapping("/{postId}/like")
 public Map<String,Object> toggleLike(@PathVariable long postId,HttpServletRequest request) {
  long uid=userId(request); ensurePost(postId);
  Integer exists=db.queryForObject("SELECT COUNT(*) FROM post_reactions WHERE post_id=? AND user_id=?",Integer.class,postId,uid);
  boolean liked=exists==null || exists==0;
  if(liked) {
   db.update("INSERT INTO post_reactions(post_id,user_id,reaction) VALUES(?,?,'like')",postId,uid);
   Long owner=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId);
   if(owner!=null && owner!=uid) db.update("INSERT INTO notifications(user_id,actor_id,type,reference_id,message) VALUES(?,?,'like',?,'आपकी पोस्ट पसंद की गई')",owner,uid,postId);
  }
  else db.update("DELETE FROM post_reactions WHERE post_id=? AND user_id=?",postId,uid);
  Integer count=db.queryForObject("SELECT COUNT(*) FROM post_reactions WHERE post_id=?",Integer.class,postId);
  return Map.of("postId",postId,"liked",liked,"likeCount",count);
 }
 @PostMapping("/{postId}/comments") @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> comment(@PathVariable long postId,@Valid @RequestBody CreateComment req,HttpServletRequest request) {
  long uid=userId(request); ensurePost(postId);
  db.update("INSERT INTO comments(post_id,user_id,body) VALUES(?,?,?)",postId,uid,req.body().trim());
  Long id=db.queryForObject("SELECT MAX(id) FROM comments WHERE post_id=? AND user_id=?",Long.class,postId,uid);
  Long owner=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId);
  if(owner!=null && owner!=uid) db.update("INSERT INTO notifications(user_id,actor_id,type,reference_id,message) VALUES(?,?,'comment',?,'आपकी पोस्ट पर टिप्पणी की गई')",owner,uid,postId);
  return Map.of("id",id,"postId",postId,"userId",uid,"body",req.body().trim(),"createdAt",LocalDateTime.now().toString());
 }
 @GetMapping("/{postId}/comments")
 public List<Map<String,Object>> comments(@PathVariable long postId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="30") int size) {
  ensurePost(postId);
  int safePage=Math.max(0,Math.min(page,10000)), safeSize=Math.max(1,Math.min(size,100));
  return db.queryForList("SELECT c.id,c.post_id AS postId,c.user_id AS userId,u.name,c.body,c.created_at AS createdAt FROM comments c JOIN users u ON u.id=c.user_id WHERE c.post_id=? ORDER BY c.created_at ASC,c.id ASC LIMIT ? OFFSET ?",postId,safeSize,safePage*safeSize);
 }
}