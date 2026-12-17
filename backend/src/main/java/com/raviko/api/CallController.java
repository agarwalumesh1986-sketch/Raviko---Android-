package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/calls")
public class CallController {
 private final JdbcTemplate db;
 public CallController(JdbcTemplate db){this.db=db;}
 public record StartCallRequest(@NotNull Long targetUserId,@NotBlank String mediaType){}
 public record SignalRequest(@NotBlank String type,@NotBlank @Size(max=20000) String payload){}
 private long me(HttpServletRequest req){
  String h=req.getHeader("Authorization");
  if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 private Map<String,Object> call(long id,long uid){
  List<Map<String,Object>> rows=db.query("SELECT id,caller_id,callee_id,media_type,status,created_at FROM call_sessions WHERE id=? AND (caller_id=? OR callee_id=?)",
   (rs,n)->Map.of("id",rs.getLong("id"),"callerId",rs.getLong("caller_id"),"calleeId",rs.getLong("callee_id"),
    "mediaType",rs.getString("media_type"),"status",rs.getString("status"),"createdAt",rs.getTimestamp("created_at").toString()),id,uid,uid);
  if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Call not found");
  return rows.get(0);
 }
 private void active(Map<String,Object> c){
  String status=String.valueOf(c.get("status"));
  if(!"ringing".equals(status)&&!"accepted".equals(status))
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Call is no longer active");
 }
 @PostMapping
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> start(@Valid @RequestBody StartCallRequest body,HttpServletRequest req){
  long uid=me(req),target=body.targetUserId();
  if(uid==target) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"You cannot call yourself");
  if(!"audio".equals(body.mediaType())&&!"video".equals(body.mediaType()))
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Call type must be audio or video");
  Integer exists=db.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Integer.class,target);
  if(exists==null||exists==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"User not found");
  Integer blocked=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,uid,target,target,uid);
  if(blocked!=null&&blocked>0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Calling is unavailable for this user");
  Integer pending=db.queryForObject("SELECT COUNT(*) FROM call_sessions WHERE ((caller_id=? AND callee_id=?) OR (caller_id=? AND callee_id=?)) AND status IN ('ringing','accepted')",Integer.class,uid,target,target,uid);
  if(pending!=null&&pending>0) throw new ResponseStatusException(HttpStatus.CONFLICT,"There is already an active call");
  db.update("INSERT INTO call_sessions(caller_id,callee_id,media_type,status) VALUES(?,?,?,'ringing')",uid,target,body.mediaType());
  Long id=db.queryForObject("SELECT MAX(id) FROM call_sessions WHERE caller_id=? AND callee_id=?",Long.class,uid,target);
  return call(id,uid);
 }
 @GetMapping("/incoming")
 public List<Map<String,Object>> incoming(HttpServletRequest req){
  long uid=me(req);
  return db.queryForList("SELECT c.id,c.caller_id AS callerId,u.name AS callerName,c.media_type AS mediaType,c.created_at AS createdAt FROM call_sessions c JOIN users u ON u.id=c.caller_id WHERE c.callee_id=? AND c.status='ringing' ORDER BY c.id DESC LIMIT 30",uid);
 }
 @GetMapping("/{id}")
 public Map<String,Object> get(@PathVariable long id,HttpServletRequest req){return call(id,me(req));}
 @PostMapping("/{id}/accept")
 public Map<String,Object> accept(@PathVariable long id,HttpServletRequest req){
  long uid=me(req); Map<String,Object> c=call(id,uid);
  if(((Number)c.get("calleeId")).longValue()!=uid) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Only the recipient can accept");
  if(!"ringing".equals(c.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"Call is no longer ringing");
  db.update("UPDATE call_sessions SET status='accepted',updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='ringing'",id);
  return call(id,uid);
 }
 @PostMapping("/{id}/decline")
 public Map<String,Object> decline(@PathVariable long id,HttpServletRequest req){
  long uid=me(req); Map<String,Object> c=call(id,uid);
  if(((Number)c.get("calleeId")).longValue()!=uid) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Only the recipient can decline");
  if(!"ringing".equals(c.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"Call is no longer ringing");
  db.update("UPDATE call_sessions SET status='declined',updated_at=CURRENT_TIMESTAMP WHERE id=?",id);
  return Map.of("id",id,"status","declined");
 }
 @PostMapping("/{id}/end")
 public Map<String,Object> end(@PathVariable long id,HttpServletRequest req){
  long uid=me(req); Map<String,Object> c=call(id,uid); active(c);
  db.update("UPDATE call_sessions SET status='ended',updated_at=CURRENT_TIMESTAMP WHERE id=?",id);
  return Map.of("id",id,"status","ended");
 }
 @PostMapping("/{id}/signals")
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> sendSignal(@PathVariable long id,@Valid @RequestBody SignalRequest body,HttpServletRequest req){
  long uid=me(req); Map<String,Object> c=call(id,uid); active(c);
  if(!List.of("offer","answer","ice").contains(body.type())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Signal type must be offer, answer or ice");
  if("offer".equals(body.type())&&((Number)c.get("callerId")).longValue()!=uid) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Only caller can send offer");
  if("answer".equals(body.type())&&((Number)c.get("calleeId")).longValue()!=uid) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Only recipient can send answer");
  db.update("INSERT INTO call_signals(call_id,sender_id,signal_type,payload) VALUES(?,?,?,?)",id,uid,body.type(),body.payload());
  Long signalId=db.queryForObject("SELECT MAX(id) FROM call_signals WHERE call_id=? AND sender_id=?",Long.class,id,uid);
  return Map.of("id",signalId,"callId",id,"type",body.type());
 }
 @GetMapping("/{id}/signals")
 public List<Map<String,Object>> signals(@PathVariable long id,@RequestParam(defaultValue="0") long afterId,HttpServletRequest req){
  long uid=me(req); Map<String,Object> c=call(id,uid); active(c);
  return db.queryForList("SELECT id,sender_id AS senderId,signal_type AS type,payload,created_at AS createdAt FROM call_signals WHERE call_id=? AND id>? AND sender_id<>? ORDER BY id LIMIT 100",id,Math.max(0,afterId),uid);
 }
}
