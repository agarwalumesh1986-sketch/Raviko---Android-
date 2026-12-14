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
 public record AddMembersRequest(@NotEmpty List<Long> memberIds){}
 public record RenameGroupRequest(@NotBlank @Size(max=120) String title){}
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

 private void groupAdmin(long chat,long uid){
  member(chat,uid);
  Integer n=db.queryForObject("SELECT COUNT(*) FROM conversations WHERE id=? AND type='group' AND created_by=?",Integer.class,chat,uid);
  if(n==null||n==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Only the group creator can manage this group");
 }
 @GetMapping("/{chatId}/members")
 public List<Map<String,Object>> groupMembers(@PathVariable long chatId,HttpServletRequest http){
  long uid=me(http); member(chatId,uid);
  Integer isGroup=db.queryForObject("SELECT COUNT(*) FROM conversations WHERE id=? AND type='group'",Integer.class,chatId);
  if(isGroup==null||isGroup==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"This is not a group chat");
  return db.queryForList("SELECT u.id,u.name,CASE WHEN c.created_by=u.id THEN true ELSE false END AS isCreator,CASE WHEN u.id=? THEN true ELSE false END AS isMe FROM conversation_members cm JOIN users u ON u.id=cm.user_id JOIN conversations c ON c.id=cm.conversation_id WHERE cm.conversation_id=? ORDER BY (c.created_by=u.id) DESC,u.name",uid,chatId);
 }
 @PostMapping("/{chatId}/members")
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> addGroupMembers(@PathVariable long chatId,@Valid @RequestBody AddMembersRequest req,HttpServletRequest http){
  long uid=me(http); groupAdmin(chatId,uid);
  Integer count=db.queryForObject("SELECT COUNT(*) FROM conversation_members WHERE conversation_id=?",Integer.class,chatId);
  Set<Long> ids=new LinkedHashSet<>(req.memberIds());
  if(ids.isEmpty()||ids.size()>50||count==null||count+ids.size()>50) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A group can have at most 50 members");
  int added=0;
  for(long id:ids){
   Integer exists=db.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Integer.class,id);
   if(exists==null||exists==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown member: "+id);
   Integer already=db.queryForObject("SELECT COUNT(*) FROM conversation_members WHERE conversation_id=? AND user_id=?",Integer.class,chatId,id);
   if(already!=null&&already>0) continue;
   Integer blocked=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,uid,id,id,uid);
   if(blocked!=null&&blocked>0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"A member is blocked");
   db.update("INSERT INTO conversation_members(conversation_id,user_id) VALUES(?,?)",chatId,id); added++;
  }
  return Map.of("chatId",chatId,"added",added);
 }
 @DeleteMapping("/{chatId}/members/me")
 public Map<String,Object> leaveGroup(@PathVariable long chatId,HttpServletRequest http){
  long uid=me(http); member(chatId,uid);
  Integer isGroup=db.queryForObject("SELECT COUNT(*) FROM conversations WHERE id=? AND type='group'",Integer.class,chatId);
  if(isGroup==null||isGroup==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Only group members can leave this way");
  Integer creator=db.queryForObject("SELECT COUNT(*) FROM conversations WHERE id=? AND created_by=?",Integer.class,chatId,uid);
  if(creator!=null&&creator>0) throw new ResponseStatusException(HttpStatus.CONFLICT,"The group creator cannot leave. Transfer ownership first.");
  db.update("DELETE FROM conversation_members WHERE conversation_id=? AND user_id=?",chatId,uid);
  return Map.of("chatId",chatId,"left",true);
 }
 @PatchMapping("/{chatId}/title")
 public Map<String,Object> renameGroup(@PathVariable long chatId,@Valid @RequestBody RenameGroupRequest req,HttpServletRequest http){
  long uid=me(http); groupAdmin(chatId,uid);
  db.update("UPDATE conversations SET title=? WHERE id=? AND type='group'",req.title().trim(),chatId);
  return Map.of("chatId",chatId,"title",req.title().trim());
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
}