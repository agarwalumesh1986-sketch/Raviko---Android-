package com.raviko.api;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
 private final JdbcTemplate db;
 public NotificationController(JdbcTemplate db){this.db=db;}
 private long me(HttpServletRequest req){
  String h=req.getHeader("Authorization");
  if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 @GetMapping
 public List<Map<String,Object>> list(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="30") int size,HttpServletRequest req){
  long uid=me(req); int p=Math.max(0,Math.min(page,10000)),s=Math.max(1,Math.min(size,100));
  return db.queryForList("SELECT n.id,n.type,n.reference_id AS referenceId,n.message,n.is_read AS isRead,n.created_at AS createdAt,n.actor_id AS actorId,u.name AS actorName FROM notifications n LEFT JOIN users u ON u.id=n.actor_id WHERE n.user_id=? ORDER BY n.id DESC LIMIT ? OFFSET ?",uid,s,p*s);
 }
 @GetMapping("/unread-count")
 public Map<String,Object> unread(HttpServletRequest req){
  long uid=me(req); Integer n=db.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id=? AND is_read=FALSE",Integer.class,uid);
  return Map.of("unreadCount",n==null?0:n);
 }
 @PostMapping("/{id}/read")
 public Map<String,Object> read(@PathVariable long id,HttpServletRequest req){
  long uid=me(req); int n=db.update("UPDATE notifications SET is_read=TRUE WHERE id=? AND user_id=?",id,uid);
  if(n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Notification not found");
  return Map.of("id",id,"isRead",true);
 }
 @PostMapping("/read-all")
 public Map<String,Object> readAll(HttpServletRequest req){
  long uid=me(req); int n=db.update("UPDATE notifications SET is_read=TRUE WHERE user_id=? AND is_read=FALSE",uid);
  return Map.of("updated",n);
 }
}