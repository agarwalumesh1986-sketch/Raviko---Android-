package com.raviko.api;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/profile")
public class ProfileController {
 private final JdbcTemplate db;
 public ProfileController(JdbcTemplate db){this.db=db;}
 public record UpdateProfileRequest(@Size(max=80) String name,@Size(max=500) String bio,@Size(max=1000) String avatarUrl,@Size(max=1000) String coverUrl,@Size(max=20) String visibility){}
 private long me(HttpServletRequest req){
  String h=req.getHeader("Authorization");
  if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 @GetMapping
 public Map<String,Object> get(HttpServletRequest req){
  long uid=me(req);
  Map<String,Object> profile=getProfileFor(uid,uid);
  profile.put("email",db.queryForObject("SELECT email FROM users WHERE id=?",String.class,uid));
  db.query("SELECT first_name AS firstName,last_name AS lastName,mobile,address FROM user_contact_details WHERE user_id=?", rs->{ if(rs.next()){ profile.put("firstName",rs.getString("firstName")); profile.put("lastName",rs.getString("lastName")); profile.put("mobile",rs.getString("mobile")); profile.put("address",rs.getString("address")); } return null; },uid);
  return profile;
 }
 @GetMapping("/{userId}")
 public Map<String,Object> getMemberProfile(@PathVariable long userId,HttpServletRequest req){
  long viewer=me(req);
  Integer exists=db.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Integer.class,userId);
  if(exists==null||exists==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Profile not found");
  Integer blocked=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,viewer,userId,userId,viewer);
  if(blocked!=null&&blocked>0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Profile not found");
  String visibility=db.query("SELECT visibility FROM profile_settings WHERE user_id=?",(rs,n)->rs.getString(1),userId).stream().findFirst().orElse("public");
  Integer following=db.queryForObject("SELECT COUNT(*) FROM follows WHERE follower_id=? AND followed_id=?",Integer.class,viewer,userId);
  if(viewer!=userId && "private".equals(visibility)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"This profile is private");
  if(viewer!=userId && "followers".equals(visibility) && (following==null||following==0)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Follow this member to view profile");
  return getProfileFor(userId,viewer);
 }
 private Map<String,Object> getProfileFor(long userId,long viewer){
  db.update("INSERT INTO user_profiles(user_id) SELECT ? WHERE NOT EXISTS (SELECT 1 FROM user_profiles WHERE user_id=?)",userId,userId);
  db.update("INSERT INTO profile_settings(user_id) SELECT ? WHERE NOT EXISTS (SELECT 1 FROM profile_settings WHERE user_id=?)",userId,userId);
  return db.queryForMap("SELECT u.id,u.name,p.bio,p.avatar_url AS avatarUrl,p.cover_url AS coverUrl,s.visibility,u.created_at AS joinedAt,(SELECT COUNT(*) FROM follows WHERE followed_id=u.id) AS followersCount,(SELECT COUNT(*) FROM follows WHERE follower_id=u.id) AS followingCount,(SELECT COUNT(*) FROM posts WHERE user_id=u.id) AS postsCount FROM users u JOIN user_profiles p ON p.user_id=u.id JOIN profile_settings s ON s.user_id=u.id WHERE u.id=?",userId);

 }
 @PatchMapping
 public Map<String,Object> update(@Valid @RequestBody UpdateProfileRequest req,HttpServletRequest http){
  long uid=me(http);
  if(req.name()==null && req.bio()==null && req.avatarUrl()==null && req.coverUrl()==null && req.visibility()==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Provide a profile field");
  db.update("INSERT INTO user_profiles(user_id) SELECT ? WHERE NOT EXISTS (SELECT 1 FROM user_profiles WHERE user_id=?)",uid,uid);
  if(req.name()!=null){
   String name=req.name().trim(); if(name.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Name cannot be empty");
   db.update("UPDATE users SET name=? WHERE id=?",name,uid);
  }
  if(req.bio()!=null) db.update("UPDATE user_profiles SET bio=?,updated_at=? WHERE user_id=?",req.bio().trim(),LocalDateTime.now(),uid);
  if(req.avatarUrl()!=null) db.update("UPDATE user_profiles SET avatar_url=?,updated_at=? WHERE user_id=?",req.avatarUrl().trim(),LocalDateTime.now(),uid);
  if(req.coverUrl()!=null) db.update("UPDATE user_profiles SET cover_url=?,updated_at=? WHERE user_id=?",req.coverUrl().trim(),LocalDateTime.now(),uid);
  if(req.visibility()!=null){
   String visibility=req.visibility().trim().toLowerCase();
   if(!java.util.Set.of("public","followers","private").contains(visibility)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid profile visibility");
   db.update("INSERT INTO profile_settings(user_id) SELECT ? WHERE NOT EXISTS (SELECT 1 FROM profile_settings WHERE user_id=?)",uid,uid);
   db.update("UPDATE profile_settings SET visibility=?,updated_at=? WHERE user_id=?",visibility,LocalDateTime.now(),uid);
  }
  return Map.of("status","updated");
 }
}