package com.raviko.api;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/chats")
public class ChatController {
 private final JdbcTemplate db;
 public ChatController(JdbcTemplate db){this.db=db;}
 public record CreateChatRequest(@NotEmpty List<Long> memberIds,@Size(max=120) String title){}
 public record SendMessageRequest(@NotBlank @Size(max=5000) String body){}
 private long me(HttpServletRequest req){
  String h=req.getHeader("Authorization");
  if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 private void member(long chat,long uid){
  Integer n=db.queryForObject("SELECT COUNT(*) FROM conversation_members WHERE conversation_id=? AND user_id=?",Integer.class,chat,uid);
  if(n==null||n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Chat not found");
 }
 @PostMapping
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> create(@Valid @RequestBody CreateChatRequest req,HttpServletRequest http){
  long uid=me(http); Set<Long> ids=new LinkedHashSet<>(req.memberIds()); ids.add(uid);
  if(ids.size()<2||ids.size()>50) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A chat needs 2 to 50 members");
  for(long id:ids){
   Integer n=db.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Integer.class,id);
   if(n==null||n==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown member");
   if(id!=uid){
    Integer blocked=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,uid,id,id,uid);
    if(blocked!=null&&blocked>0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"A member is blocked");
   }
  }
  boolean group=ids.size()>2;
  if(!group){
   List<Long> existing=db.query("SELECT c.id FROM conversations c JOIN conversation_members a ON a.conversation_id=c.id JOIN conversation_members b ON b.conversation_id=c.id WHERE c.type='direct' AND a.user_id=? AND b.user_id=? AND (SELECT COUNT(*) FROM conversation_members x WHERE x.conversation_id=c.id)=2",(rs,n)->rs.getLong(1),uid,req.memberIds().get(0));
   if(!existing.isEmpty()) return Map.of("id",existing.get(0),"type","direct","existing",true);
  }
  db.update("INSERT INTO conversations(type,title,created_by) VALUES(?,?,?)",group?"group":"direct",group?(req.title()==null||req.title().isBlank()?"New group":req.title().trim()):null,uid);
  Long chat=db.queryForObject("SELECT MAX(id) FROM conversations WHERE created_by=?",Long.class,uid);
  for(long id:ids) db.update("INSERT INTO conversation_members(conversation_id,user_id) VALUES(?,?)",chat,id);
  return Map.of("id",chat,"type",group?"group":"direct","existing",false);
 }
 @GetMapping
 public List<Map<String,Object>> list(HttpServletRequest http){
  long uid=me(http);
  return db.queryForList("SELECT c.id,c.type,c.title,c.created_at AS createdAt,(SELECT m.body FROM messages m WHERE m.conversation_id=c.id ORDER BY m.id DESC LIMIT 1) AS lastMessage,(SELECT MAX(m.created_at) FROM messages m WHERE m.conversation_id=c.id) AS lastMessageAt FROM conversations c JOIN conversation_members cm ON cm.conversation_id=c.id WHERE cm.user_id=? ORDER BY COALESCE((SELECT MAX(m.id) FROM messages m WHERE m.conversation_id=c.id),c.id) DESC",uid);
 }
 @GetMapping("/{chatId}/messages")
 public List<Map<String,Object>> messages(@PathVariable long chatId,@RequestParam(defaultValue="0") int beforeId,@RequestParam(defaultValue="30") int limit,HttpServletRequest http){
  long uid=me(http); member(chatId,uid); int safe=Math.max(1,Math.min(limit,100));
  return db.queryForList("SELECT m.id,m.sender_id AS senderId,u.name AS senderName,m.body,m.created_at AS createdAt FROM messages m JOIN users u ON u.id=m.sender_id WHERE m.conversation_id=? AND (?=0 OR m.id<?) ORDER BY m.id DESC LIMIT ?",chatId,beforeId,beforeId,safe);
 }
 @PostMapping("/{chatId}/messages")
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> send(@PathVariable long chatId,@Valid @RequestBody SendMessageRequest req,HttpServletRequest http){
  long uid=me(http); member(chatId,uid);
  db.update("INSERT INTO messages(conversation_id,sender_id,body) VALUES(?,?,?)",chatId,uid,req.body().trim());
  Long id=db.queryForObject("SELECT MAX(id) FROM messages WHERE conversation_id=? AND sender_id=?",Long.class,chatId,uid);
  db.update("INSERT INTO notifications(user_id,actor_id,type,reference_id,message) SELECT user_id,?,'message',?,'आपको नया संदेश मिला है' FROM conversation_members WHERE conversation_id=? AND user_id<>?",uid,id,chatId,uid);
  return Map.of("id",id,"chatId",chatId,"senderId",uid,"body",req.body().trim());
 }
 public record GroupTitleRequest(@NotBlank @Size(max=120) String title){}
 public record AddMembersRequest(@NotEmpty List<Long> memberIds){}
 private void groupCreator(long chat,long uid){
  var rows=db.query("SELECT created_by,type FROM conversations WHERE id=?",(rs,n)->Map.of("creator",rs.getLong(1),"type",rs.getString(2)),chat);
  if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Chat not found");
  if(!"group".equals(rows.get(0).get("type"))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"This is not a group chat");
  if(((Number)rows.get(0).get("creator")).longValue()!=uid) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Only the group creator can manage members");
 }
 @GetMapping("/{chatId}/members")
 public List<Map<String,Object>> members(@PathVariable long chatId,HttpServletRequest http){
  long uid=me(http); member(chatId,uid);
  return db.queryForList("SELECT u.id,u.name,cm.joined_at AS joinedAt FROM conversation_members cm JOIN users u ON u.id=cm.user_id WHERE cm.conversation_id=? ORDER BY cm.joined_at",chatId);
 }
 @PatchMapping("/{chatId}/title")
 public Map<String,Object> renameGroup(@PathVariable long chatId,@Valid @RequestBody GroupTitleRequest req,HttpServletRequest http){
  long uid=me(http); groupCreator(chatId,uid);
  db.update("UPDATE conversations SET title=? WHERE id=?",req.title().trim(),chatId);
  return Map.of("id",chatId,"title",req.title().trim());
 }
 @PostMapping("/{chatId}/members")
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> addMembers(@PathVariable long chatId,@Valid @RequestBody AddMembersRequest req,HttpServletRequest http){
  long uid=me(http); groupCreator(chatId,uid);
  LinkedHashSet<Long> ids=new LinkedHashSet<>(req.memberIds());
  if(ids.isEmpty()||ids.size()>50) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose 1 to 50 members");
  Integer current=db.queryForObject("SELECT COUNT(*) FROM conversation_members WHERE conversation_id=?",Integer.class,chatId);
  if(current==null||current+ids.size()>50) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A group can have at most 50 members");
  for(long id:ids){
   Integer exists=db.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Integer.class,id);
   if(exists==null||exists==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown member");
   Integer blocked=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,uid,id,id,uid);
   if(blocked!=null&&blocked>0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"A member is blocked");
   Integer already=db.queryForObject("SELECT COUNT(*) FROM conversation_members WHERE conversation_id=? AND user_id=?",Integer.class,chatId,id);
   if(already==null||already==0) db.update("INSERT INTO conversation_members(conversation_id,user_id) VALUES(?,?)",chatId,id);
  }
  return Map.of("chatId",chatId,"added",ids.size());
 }
 @PostMapping("/{chatId}/leave")
 public Map<String,Object> leaveGroup(@PathVariable long chatId,HttpServletRequest http){
  long uid=me(http); member(chatId,uid);
  Integer isGroup=db.queryForObject("SELECT COUNT(*) FROM conversations WHERE id=? AND type='group'",Integer.class,chatId);
  if(isGroup==null||isGroup==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Direct chats cannot be left");
  db.update("DELETE FROM conversation_members WHERE conversation_id=? AND user_id=?",chatId,uid);
  return Map.of("chatId",chatId,"left",true);
 }
 @DeleteMapping("/{chatId}/members/{userId}")
 public Map<String,Object> removeMember(@PathVariable long chatId,@PathVariable long userId,HttpServletRequest http){
  long uid=me(http); member(chatId,uid);
  if(uid!=userId) groupCreator(chatId,uid);
  else {
   Integer isGroup=db.queryForObject("SELECT COUNT(*) FROM conversations WHERE id=? AND type='group'",Integer.class,chatId);
   if(isGroup==null||isGroup==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Direct chats cannot be left this way");
  }
  int n=db.update("DELETE FROM conversation_members WHERE conversation_id=? AND user_id=?",chatId,userId);
  if(n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Member not found");
  return Map.of("chatId",chatId,"userId",userId,"removed",true);
 }

}