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
@RequestMapping("/api/users")
public class SocialController {
 private final JdbcTemplate db;
 public SocialController(JdbcTemplate db) { this.db=db; }
 private long me(HttpServletRequest req) {
  String h=req.getHeader("Authorization");
  if(h==null || !h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 private void exists(long id) {
  Integer n=db.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Integer.class,id);
  if(n==null || n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"User not found");
 }
 private void notBlockedEitherWay(long a,long b) {
  Integer n=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,a,b,b,a);
  if(n!=null && n>0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"User relationship unavailable");
 }
 @GetMapping("/suggestions")
 public List<Map<String,Object>> suggestions(@RequestParam(defaultValue="10") int limit,HttpServletRequest req) {
  long uid=me(req);
  int safe=Math.max(1,Math.min(limit,20));
  return db.queryForList(
   "SELECT u.id,u.name FROM users u WHERE u.id<>? " +
   "AND NOT EXISTS (SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=u.id) " +
   "AND NOT EXISTS (SELECT 1 FROM friend_requests r WHERE ((r.sender_id=? AND r.receiver_id=u.id) OR (r.sender_id=u.id AND r.receiver_id=?)) AND r.status IN ('pending','accepted')) " +
   "AND NOT EXISTS (SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=u.id) OR (b.blocker_id=u.id AND b.blocked_id=?)) " +
   "AND NOT EXISTS (SELECT 1 FROM dismissed_suggestions d WHERE d.user_id=? AND d.dismissed_user_id=u.id) " +
   "ORDER BY u.created_at DESC LIMIT ?",uid,uid,uid,uid,uid,uid,uid,safe);
 }
 @DeleteMapping("/suggestions/{id}")
 public Map<String,Object> dismissSuggestion(@PathVariable long id,HttpServletRequest req) {
  long uid=me(req);
  if(uid==id) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Cannot dismiss yourself");
  exists(id);
  db.update("INSERT INTO dismissed_suggestions(user_id,dismissed_user_id) VALUES(?,?)",uid,id);
  return Map.of("dismissed",true,"userId",id);
 }
 @GetMapping("/search")
 public List<Map<String,Object>> search(@RequestParam String q,@RequestParam(defaultValue="20") int limit,HttpServletRequest req) {
  long uid=me(req); String term=q==null?"":q.trim();
  if(term.length()<2) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Search needs at least 2 characters");
  int safe=Math.max(1,Math.min(limit,30));
  return db.queryForList("SELECT id,name FROM users WHERE id<>? AND (LOWER(name) LIKE LOWER(?) OR LOWER(email) LIKE LOWER(?)) AND id NOT IN (SELECT blocked_id FROM blocks WHERE blocker_id=?) AND id NOT IN (SELECT blocker_id FROM blocks WHERE blocked_id=?) ORDER BY name LIMIT ?",uid,"%"+term+"%","%"+term+"%",uid,uid,safe);
 }
 @PostMapping("/{id}/follow")
 public Map<String,Object> follow(@PathVariable long id,HttpServletRequest req) {
  long uid=me(req); if(uid==id) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Cannot follow yourself");
  exists(id); notBlockedEitherWay(uid,id);
  Integer already=db.queryForObject("SELECT COUNT(*) FROM follows WHERE follower_id=? AND followed_id=?",Integer.class,uid,id);
  if(already==null || already==0) db.update("INSERT INTO follows(follower_id,followed_id) VALUES(?,?)",uid,id);
  return Map.of("following",true,"userId",id);
 }
 @DeleteMapping("/{id}/follow")
 public Map<String,Object> unfollow(@PathVariable long id,HttpServletRequest req) {
  long uid=me(req); db.update("DELETE FROM follows WHERE follower_id=? AND followed_id=?",uid,id);
  return Map.of("following",false,"userId",id);
 }
 @PostMapping("/{id}/friend-request")
 public Map<String,Object> requestFriend(@PathVariable long id,HttpServletRequest req) {
  long uid=me(req); if(uid==id) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Cannot add yourself");
  exists(id); notBlockedEitherWay(uid,id);
  Integer pending=db.queryForObject("SELECT COUNT(*) FROM friend_requests WHERE sender_id=? AND receiver_id=? AND status='pending'",Integer.class,uid,id);
  if(pending!=null && pending>0) return Map.of("status","pending","userId",id);
  db.update("INSERT INTO friend_requests(sender_id,receiver_id,status) VALUES(?,?,'pending')",uid,id);
  Long requestId=db.queryForObject("SELECT MAX(id) FROM friend_requests WHERE sender_id=? AND receiver_id=?",Long.class,uid,id);
  db.update("INSERT INTO notifications(user_id,actor_id,type,reference_id,message) VALUES(?,?,'friend_request',?,'आपको फ्रेंड रिक्वेस्ट मिली है')",id,uid,requestId);
  return Map.of("status","pending","userId",id);
 }
 @GetMapping("/friend-requests")
 public List<Map<String,Object>> inbox(HttpServletRequest req) {
  long uid=me(req);
  return db.queryForList("SELECT f.id,f.sender_id AS senderId,u.name AS senderName,f.created_at AS createdAt FROM friend_requests f JOIN users u ON u.id=f.sender_id WHERE f.receiver_id=? AND f.status='pending' ORDER BY f.created_at DESC",uid);
 }
 @PostMapping("/friend-requests/{requestId}/accept")
 public Map<String,Object> accept(@PathVariable long requestId,HttpServletRequest req) {
  long uid=me(req);
  int n=db.update("UPDATE friend_requests SET status='accepted',updated_at=? WHERE id=? AND receiver_id=? AND status='pending'",LocalDateTime.now(),requestId,uid);
  if(n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Pending request not found");
  Long sender=db.queryForObject("SELECT sender_id FROM friend_requests WHERE id=?",Long.class,requestId);
  db.update("INSERT INTO notifications(user_id,actor_id,type,reference_id,message) VALUES(?,?,'friend_accepted',?,'आपकी फ्रेंड रिक्वेस्ट स्वीकार हुई')",sender,uid,requestId);
  return Map.of("requestId",requestId,"status","accepted");
 }
 @PostMapping("/friend-requests/{requestId}/decline")
 public Map<String,Object> decline(@PathVariable long requestId,HttpServletRequest req) {
  long uid=me(req);
  int n=db.update("UPDATE friend_requests SET status='declined',updated_at=? WHERE id=? AND receiver_id=? AND status='pending'",LocalDateTime.now(),requestId,uid);
  if(n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Pending request not found");
  return Map.of("requestId",requestId,"status","declined");
 }
 @GetMapping("/blocked")
 public List<Map<String,Object>> blockedUsers(HttpServletRequest req) {
  long uid=me(req);
  List<Map<String,Object>> rows=db.queryForList("SELECT u.id,u.name,b.created_at FROM blocks b JOIN users u ON u.id=b.blocked_id WHERE b.blocker_id=? ORDER BY b.created_at DESC,u.name",uid);
  return rows.stream().map(row -> Map.<String,Object>of(
   "id",row.get("ID"),"name",row.get("NAME"),"blockedAt",row.get("CREATED_AT")
  )).toList();
 }
 @PostMapping("/{id}/block")
 public Map<String,Object> block(@PathVariable long id,HttpServletRequest req) {
  long uid=me(req); if(uid==id) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Cannot block yourself");
  exists(id);
  Integer already=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE blocker_id=? AND blocked_id=?",Integer.class,uid,id);
  if(already==null || already==0) db.update("INSERT INTO blocks(blocker_id,blocked_id) VALUES(?,?)",uid,id);
  db.update("DELETE FROM follows WHERE (follower_id=? AND followed_id=?) OR (follower_id=? AND followed_id=?)",uid,id,id,uid);
  db.update("UPDATE friend_requests SET status='cancelled',updated_at=? WHERE status='pending' AND ((sender_id=? AND receiver_id=?) OR (sender_id=? AND receiver_id=?))",LocalDateTime.now(),uid,id,id,uid);
  return Map.of("blocked",true,"userId",id);
 }
 @DeleteMapping("/{id}/block")
 public Map<String,Object> unblock(@PathVariable long id,HttpServletRequest req) {
  long uid=me(req); db.update("DELETE FROM blocks WHERE blocker_id=? AND blocked_id=?",uid,id);
  return Map.of("blocked",false,"userId",id);
 }
}