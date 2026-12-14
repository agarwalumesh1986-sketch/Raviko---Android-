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
import java.util.LinkedHashMap;

@RestController
@RequestMapping("/api/posts")
public class PostController {
 private final JdbcTemplate db;
 public PostController(JdbcTemplate db) { this.db=db; }
 public record CreatePost(@Size(max=5000) String body, String mediaId) {}
 public record CreateComment(@NotBlank @Size(max=2000) String body) {}
 private long userId(HttpServletRequest request) {
  String header=request.getHeader("Authorization");
  if(header==null || !header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  String token=header.substring(7).trim();
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(token),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 private void ensureCanViewPosts(long ownerId,HttpServletRequest request) {
  long viewer=userId(request);
  if(viewer==ownerId) return;
  Integer blocked=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,viewer,ownerId,ownerId,viewer);
  if(blocked!=null && blocked>0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Content not found");
  String visibility=db.query("SELECT visibility FROM profile_settings WHERE user_id=?",(rs,n)->rs.getString(1),ownerId)
      .stream().findFirst().orElse("public");
  if("private".equals(visibility)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"This profile is private");
  if("followers".equals(visibility)){
   Integer follows=db.queryForObject("SELECT COUNT(*) FROM follows WHERE follower_id=? AND followed_id=?",Integer.class,viewer,ownerId);
   if(follows==null || follows==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Follow this member to view their posts");
  }
 }
 private void ensurePost(long postId) {
  Integer count=db.queryForObject("SELECT COUNT(*) FROM posts WHERE id=?",Integer.class,postId);
  if(count==null || count==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Post not found");
 }
 @PostMapping @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> create(@Valid @RequestBody CreatePost post,HttpServletRequest request) {
  long uid=userId(request);
  String body=post.body()==null?"":post.body().trim();
  if(body.isEmpty() && (post.mediaId()==null || post.mediaId().isBlank()))
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Post text or media is required");
  db.update("INSERT INTO posts(user_id,body) VALUES(?,?)",uid,body);
  Long id=db.queryForObject("SELECT MAX(id) FROM posts WHERE user_id=?",Long.class,uid);
  if(post.mediaId()!=null && !post.mediaId().isBlank()) {
   Integer owned=db.queryForObject("SELECT COUNT(*) FROM media_assets WHERE id=? AND user_id=?",Integer.class,post.mediaId(),uid);
   if(owned==null || owned==0) {
    db.update("DELETE FROM posts WHERE id=?",id);
    throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Media does not belong to this account");
   }
   db.update("INSERT INTO post_media(post_id,media_id) VALUES(?,?)",id,post.mediaId());
  }
  return Map.of("id",id,"userId",uid,"body",body,"createdAt",LocalDateTime.now().toString());
 }
 @GetMapping
 public List<Map<String,Object>> feed(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpServletRequest request) {
  long viewer=userId(request);
  int safePage=Math.max(0,Math.min(page,10000)), safeSize=Math.max(1,Math.min(size,50));
  String sql="SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt,"+
   "(SELECT COUNT(*) FROM post_reactions r WHERE r.post_id=p.id) AS likeCount,"+
   "(SELECT COUNT(*) FROM comments c WHERE c.post_id=p.id) AS commentCount,"+
   "(SELECT COUNT(*) FROM post_daily_views v WHERE v.post_id=p.id) AS viewsCount,"+
   "(SELECT pm.media_id FROM post_media pm WHERE pm.post_id=p.id LIMIT 1) AS mediaId,"+
   "(SELECT ma.content_type FROM post_media pm JOIN media_assets ma ON ma.id=pm.media_id WHERE pm.post_id=p.id LIMIT 1) AS mediaType "+
   "FROM posts p JOIN users u ON u.id=p.user_id LEFT JOIN profile_settings ps ON ps.user_id=p.user_id "+
   "WHERE (p.user_id=? OR COALESCE(ps.visibility,'public')='public' OR "+
   "(COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=p.user_id))) "+
   "AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=p.user_id) OR (b.blocker_id=p.user_id AND b.blocked_id=?)) "+
   "ORDER BY p.created_at DESC,p.id DESC LIMIT ? OFFSET ?";
  return db.queryForList(sql,viewer,viewer,viewer,viewer,safeSize,safePage*safeSize);
 }
 @GetMapping("/search")
 public List<Map<String,Object>> search(@RequestParam String q,@RequestParam(defaultValue="30") int limit,HttpServletRequest request) {
  long viewer=userId(request);
  String term=q==null?"":q.trim();
  if(term.length()<2) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Search needs at least 2 characters");
  int safeLimit=Math.max(1,Math.min(limit,50));
  String pattern="%"+term+"%";
  List<Map<String,Object>> rows=db.queryForList("""
   SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt,
    (SELECT COUNT(*) FROM post_reactions r WHERE r.post_id=p.id) AS likeCount,
    (SELECT COUNT(*) FROM comments c WHERE c.post_id=p.id) AS commentCount,
    (SELECT pm.media_id FROM post_media pm WHERE pm.post_id=p.id LIMIT 1) AS mediaId,
    (SELECT ma.content_type FROM post_media pm JOIN media_assets ma ON ma.id=pm.media_id WHERE pm.post_id=p.id LIMIT 1) AS mediaType
   FROM posts p JOIN users u ON u.id=p.user_id LEFT JOIN profile_settings ps ON ps.user_id=p.user_id
   WHERE LOWER(p.body) LIKE LOWER(?)
    AND (p.user_id=? OR COALESCE(ps.visibility,'public')='public'
      OR (COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=p.user_id)))
    AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=p.user_id) OR (b.blocker_id=p.user_id AND b.blocked_id=?))
   ORDER BY p.created_at DESC,p.id DESC LIMIT ?
   """,pattern,viewer,viewer,viewer,viewer,safeLimit);
  List<Map<String,Object>> result=new java.util.ArrayList<>();
  for(Map<String,Object> row:rows){
   Map<String,Object> item=new LinkedHashMap<>();
   row.forEach((key,value)->{
    String normalized=switch(key.toUpperCase(java.util.Locale.ROOT)){
     case "USERID" -> "userId"; case "CREATEDAT" -> "createdAt";
     case "LIKECOUNT" -> "likeCount"; case "COMMENTCOUNT" -> "commentCount";
     case "MEDIAID" -> "mediaId"; case "MEDIATYPE" -> "mediaType";
     default -> key.toLowerCase(java.util.Locale.ROOT);
    };
    item.put(normalized,value);
   });
   result.add(item);
  }
  return result;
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
  db.update("DELETE FROM post_media WHERE post_id=?",postId);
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
  Long postOwner=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId); ensureCanViewPosts(postOwner,request);
  String reason=body.getOrDefault("reason","").trim();
  if(reason.isEmpty() || reason.length()>500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A report reason is required (max 500 characters)");
  Integer existing=db.queryForObject("SELECT COUNT(*) FROM post_reports WHERE post_id=? AND reporter_id=?",Integer.class,postId,uid);
  if(existing==null || existing==0) db.update("INSERT INTO post_reports(post_id,reporter_id,reason) VALUES(?,?,?)",postId,uid,reason);
  return Map.of("postId",postId,"status","pending");
 }
 @PostMapping("/{postId}/view")
 public Map<String,Object> recordView(@PathVariable long postId,HttpServletRequest request) {
  long viewer=userId(request); ensurePost(postId);
  Long owner=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId);
  ensureCanViewPosts(owner,request);
  if(owner==viewer) return Map.of("postId",postId,"counted",false,"reason","own_post");
  java.sql.Date today=java.sql.Date.valueOf(java.time.LocalDate.now());
  Integer existing=db.queryForObject("SELECT COUNT(*) FROM post_daily_views WHERE post_id=? AND viewer_id=? AND view_date=?",Integer.class,postId,viewer,today);
  boolean counted=existing==null||existing==0;
  if(counted) db.update("INSERT INTO post_daily_views(post_id,viewer_id,view_date) VALUES(?,?,?)",postId,viewer,today);
  Integer total=db.queryForObject("SELECT COUNT(*) FROM post_daily_views WHERE post_id=?",Integer.class,postId);
  return Map.of("postId",postId,"counted",counted,"viewsCount",total==null?0:total,"viewType","unique_viewer_per_day");
 }
 @PostMapping("/{postId}/like")
 public Map<String,Object> toggleLike(@PathVariable long postId,HttpServletRequest request) {
  long uid=userId(request); ensurePost(postId);
  Long ownerCheck=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId); ensureCanViewPosts(ownerCheck,request);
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
  Long postOwner=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId); ensureCanViewPosts(postOwner,request);
  db.update("INSERT INTO comments(post_id,user_id,body) VALUES(?,?,?)",postId,uid,req.body().trim());
  Long id=db.queryForObject("SELECT MAX(id) FROM comments WHERE post_id=? AND user_id=?",Long.class,postId,uid);
  Long owner=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId);
  if(owner!=null && owner!=uid) db.update("INSERT INTO notifications(user_id,actor_id,type,reference_id,message) VALUES(?,?,'comment',?,'आपकी पोस्ट पर टिप्पणी की गई')",owner,uid,postId);
  return Map.of("id",id,"postId",postId,"userId",uid,"body",req.body().trim(),"createdAt",LocalDateTime.now().toString());
 }
 @GetMapping("/{postId}/comments")
 public List<Map<String,Object>> comments(@PathVariable long postId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="30") int size,HttpServletRequest request) {
  ensurePost(postId);
  Long postOwner=db.queryForObject("SELECT user_id FROM posts WHERE id=?",Long.class,postId); ensureCanViewPosts(postOwner,request);
  int safePage=Math.max(0,Math.min(page,10000)), safeSize=Math.max(1,Math.min(size,100));
  return db.queryForList("SELECT c.id,c.post_id AS postId,c.user_id AS userId,u.name,c.body,c.created_at AS createdAt FROM comments c JOIN users u ON u.id=c.user_id WHERE c.post_id=? ORDER BY c.created_at ASC,c.id ASC LIMIT ? OFFSET ?",postId,safeSize,safePage*safeSize);
 }
}