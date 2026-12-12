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
 private long userId(HttpServletRequest request) {
  String header=request.getHeader("Authorization");
  if(header==null || !header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  String token=header.substring(7).trim();
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(token),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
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
  return db.queryForList("SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt FROM posts p JOIN users u ON u.id=p.user_id ORDER BY p.created_at DESC,p.id DESC LIMIT ? OFFSET ?",safeSize,safePage*safeSize);
 }
}