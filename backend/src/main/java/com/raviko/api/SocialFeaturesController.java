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
@RequestMapping("/api")
public class SocialFeaturesController {
 private final JdbcTemplate db;
 public SocialFeaturesController(JdbcTemplate db){this.db=db;}
 private long me(HttpServletRequest req){
  String h=req.getHeader("Authorization");
  if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 public record StoryRequest(@NotBlank String mediaId,@Size(max=500) String caption){}
 @PostMapping("/stories") @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> createStory(@Valid @RequestBody StoryRequest req,HttpServletRequest http){
  long uid=me(http);
  Integer owned=db.queryForObject("SELECT COUNT(*) FROM media_assets WHERE id=? AND user_id=? AND (content_type LIKE 'image/%' OR content_type LIKE 'video/%')",Integer.class,req.mediaId(),uid);
  if(owned==null||owned==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Upload an image or video first");
  LocalDateTime now=LocalDateTime.now(), expiry=now.plusHours(24);
  db.update("INSERT INTO stories(user_id,media_id,caption,expires_at) VALUES(?,?,?,?)",uid,req.mediaId(),req.caption()==null?"":req.caption().trim(),expiry);
  Long id=db.queryForObject("SELECT MAX(id) FROM stories WHERE user_id=?",Long.class,uid);
  return Map.of("id",id,"mediaId",req.mediaId(),"caption",req.caption()==null?"":req.caption(),"expiresAt",expiry.toString());
 }
 @GetMapping("/stories")
 public List<Map<String,Object>> stories(HttpServletRequest http){
  long uid=me(http);
  return db.queryForList("SELECT s.id,s.user_id AS userId,(s.user_id=?) AS isOwner,u.name,s.media_id AS mediaId,m.content_type AS mediaType,s.caption,s.created_at AS createdAt,s.expires_at AS expiresAt FROM stories s JOIN users u ON u.id=s.user_id JOIN media_assets m ON m.id=s.media_id WHERE s.expires_at>? AND (s.user_id=? OR EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=s.user_id) OR COALESCE((SELECT visibility FROM profile_settings ps WHERE ps.user_id=s.user_id),'public')='public') AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=s.user_id) OR (b.blocker_id=s.user_id AND b.blocked_id=?)) ORDER BY s.created_at DESC",uid,LocalDateTime.now(),uid,uid,uid,uid);
 }
 @DeleteMapping("/stories/{id}")
 public Map<String,Object> deleteStory(@PathVariable long id,HttpServletRequest http){
  long uid=me(http); int n=db.update("DELETE FROM stories WHERE id=? AND user_id=?",id,uid);
  if(n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Story not found");
  return Map.of("deleted",true,"id",id);
 }

 public record ListingRequest(@NotBlank @Size(max=120) String title,@Size(max=2000) String description,@NotNull Long priceMinor,@NotBlank @Size(max=60) String category,@NotBlank @Size(max=80) String city,String mediaId){}
 @PostMapping("/marketplace/listings") @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> createListing(@Valid @RequestBody ListingRequest r,HttpServletRequest http){
  long uid=me(http);
  if(r.priceMinor()<0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Price cannot be negative");
  if(r.mediaId()!=null&&!r.mediaId().isBlank()){
   Integer owned=db.queryForObject("SELECT COUNT(*) FROM media_assets WHERE id=? AND user_id=?",Integer.class,r.mediaId(),uid);
   if(owned==null||owned==0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Media does not belong to this account");
  }
  db.update("INSERT INTO marketplace_listings(seller_id,title,description,price_minor,category,city,media_id) VALUES(?,?,?,?,?,?,?)",uid,r.title().trim(),r.description()==null?"":r.description().trim(),r.priceMinor(),r.category().trim(),r.city().trim(),r.mediaId());
  Long id=db.queryForObject("SELECT MAX(id) FROM marketplace_listings WHERE seller_id=?",Long.class,uid);
  return Map.of("id",id,"status","active");
 }
 @GetMapping("/marketplace/listings")
 public List<Map<String,Object>> listings(@RequestParam(required=false) String q,@RequestParam(required=false) String category,@RequestParam(required=false) String city,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpServletRequest http){
  long uid=me(http); int limit=Math.max(1,Math.min(size,50)),offset=Math.max(0,Math.min(page,10000))*limit;
  String term=q==null?"":q.trim(),cat=category==null?"":category.trim(),place=city==null?"":city.trim();
  return db.queryForList("SELECT l.id,l.seller_id AS sellerId,(l.seller_id=?) AS isOwner,u.name AS sellerName,l.title,l.description,l.price_minor AS priceMinor,l.currency,l.category,l.city,l.media_id AS mediaId,l.status,l.created_at AS createdAt FROM marketplace_listings l JOIN users u ON u.id=l.seller_id WHERE l.status='active' AND (?='' OR LOWER(l.title) LIKE LOWER(?) OR LOWER(l.description) LIKE LOWER(?)) AND (?='' OR LOWER(l.category)=LOWER(?)) AND (?='' OR LOWER(l.city)=LOWER(?)) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=l.seller_id) OR (b.blocker_id=l.seller_id AND b.blocked_id=?)) ORDER BY l.created_at DESC LIMIT ? OFFSET ?",uid,term,"%"+term+"%","%"+term+"%",cat,cat,place,place,uid,uid,limit,offset);
 }
 @PatchMapping("/marketplace/listings/{id}/status")
 public Map<String,Object> updateListingStatus(@PathVariable long id,@RequestBody Map<String,String> body,HttpServletRequest http){
  long uid=me(http); String status=body.getOrDefault("status","").trim().toLowerCase();
  if(!List.of("active","sold","removed").contains(status)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid listing status");
  int n=db.update("UPDATE marketplace_listings SET status=?,updated_at=? WHERE id=? AND seller_id=?",status,LocalDateTime.now(),id,uid);
  if(n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Your listing was not found");
  return Map.of("id",id,"status",status);
 }

 public record EventRequest(@NotBlank @Size(max=120) String title,@Size(max=2000) String description,@NotBlank @Size(max=200) String location,@NotBlank String startsAt,String endsAt,@Size(max=16) String visibility){}
 @PostMapping("/events") @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> createEvent(@Valid @RequestBody EventRequest r,HttpServletRequest http){
  long uid=me(http); LocalDateTime start=parse(r.startsAt()),end=r.endsAt()==null||r.endsAt().isBlank()?null:parse(r.endsAt());
  if(end!=null&&!end.isAfter(start)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Event end must be after start");
  String visibility=r.visibility()==null?"public":r.visibility().trim().toLowerCase();
  if(!List.of("public","followers","private").contains(visibility)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid visibility");
  db.update("INSERT INTO events(host_id,title,description,location,starts_at,ends_at,visibility) VALUES(?,?,?,?,?,?,?)",uid,r.title().trim(),r.description()==null?"":r.description().trim(),r.location().trim(),start,end,visibility);
  Long id=db.queryForObject("SELECT MAX(id) FROM events WHERE host_id=?",Long.class,uid);
  return Map.of("id",id,"title",r.title(),"startsAt",start.toString(),"visibility",visibility);
 }
 @GetMapping("/events")
 public List<Map<String,Object>> events(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpServletRequest http){
  long uid=me(http); int limit=Math.max(1,Math.min(size,50)),offset=Math.max(0,Math.min(page,10000))*limit;
  return db.queryForList("SELECT e.id,e.host_id AS hostId,u.name AS hostName,e.title,e.description,e.location,e.starts_at AS startsAt,e.ends_at AS endsAt,e.visibility,(SELECT response FROM event_responses er WHERE er.event_id=e.id AND er.user_id=?) AS myResponse,(SELECT COUNT(*) FROM event_responses er WHERE er.event_id=e.id AND er.response='going') AS goingCount FROM events e JOIN users u ON u.id=e.host_id WHERE (e.visibility='public' OR e.host_id=? OR (e.visibility='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=e.host_id))) AND e.starts_at>? AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=e.host_id) OR (b.blocker_id=e.host_id AND b.blocked_id=?)) ORDER BY e.starts_at LIMIT ? OFFSET ?",uid,uid,uid,LocalDateTime.now(),uid,uid,limit,offset);
 }
 @PutMapping("/events/{id}/response")
 public Map<String,Object> eventResponse(@PathVariable long id,@RequestBody Map<String,String> body,HttpServletRequest http){
  long uid=me(http); String response=body.getOrDefault("response","").trim().toLowerCase();
  if(!List.of("interested","going","not_going").contains(response)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid event response");
  Integer exists=db.queryForObject("SELECT COUNT(*) FROM events WHERE id=?",Integer.class,id);
  if(exists==null||exists==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Event not found");
  int changed=db.update("UPDATE event_responses SET response=?,updated_at=? WHERE event_id=? AND user_id=?",response,LocalDateTime.now(),id,uid);
  if(changed==0) db.update("INSERT INTO event_responses(event_id,user_id,response,updated_at) VALUES(?,?,?,?)",id,uid,response,LocalDateTime.now());
  return Map.of("eventId",id,"response",response);
 }

 @GetMapping("/reels")
 public List<Map<String,Object>> reels(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpServletRequest http){
  long uid=me(http); int limit=Math.max(1,Math.min(size,30)),offset=Math.max(0,Math.min(page,10000))*limit;
  return db.queryForList("SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt,ma.id AS mediaId,ma.content_type AS mediaType,(SELECT COUNT(*) FROM post_reactions r WHERE r.post_id=p.id) AS likeCount,(SELECT COUNT(*) FROM comments c WHERE c.post_id=p.id) AS commentCount FROM posts p JOIN users u ON u.id=p.user_id JOIN post_media pm ON pm.post_id=p.id JOIN media_assets ma ON ma.id=pm.media_id LEFT JOIN profile_settings ps ON ps.user_id=p.user_id WHERE ma.content_type LIKE 'video/%' AND (p.user_id=? OR COALESCE(ps.visibility,'public')='public' OR (COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=p.user_id))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=p.user_id) OR (b.blocker_id=p.user_id AND b.blocked_id=?)) ORDER BY p.created_at DESC LIMIT ? OFFSET ?",uid,uid,uid,uid,limit,offset);
 }
 @GetMapping("/search")
 public Map<String,Object> searchAll(@RequestParam String q,@RequestParam(defaultValue="10") int limit,HttpServletRequest http){
  long uid=me(http); String term=q==null?"":q.trim();
  if(term.length()<2) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Search needs at least 2 characters");
  int safe=Math.max(1,Math.min(limit,20)); String like="%"+term+"%";
  List<Map<String,Object>> people=db.queryForList("SELECT id,name FROM users WHERE id<>? AND LOWER(name) LIKE LOWER(?) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=users.id) OR (b.blocker_id=users.id AND b.blocked_id=?)) ORDER BY name LIMIT ?",uid,like,uid,uid,safe);
  List<Map<String,Object>> posts=db.queryForList("SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt FROM posts p JOIN users u ON u.id=p.user_id LEFT JOIN profile_settings ps ON ps.user_id=p.user_id WHERE LOWER(p.body) LIKE LOWER(?) AND (p.user_id=? OR COALESCE(ps.visibility,'public')='public') AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=p.user_id) OR (b.blocker_id=p.user_id AND b.blocked_id=?)) ORDER BY p.created_at DESC LIMIT ?",like,uid,uid,uid,safe);
  List<Map<String,Object>> listings=db.queryForList("SELECT id,title,price_minor AS priceMinor,category,city FROM marketplace_listings WHERE status='active' AND (LOWER(title) LIKE LOWER(?) OR LOWER(description) LIKE LOWER(?)) ORDER BY created_at DESC LIMIT ?",like,like,safe);
  return Map.of("people",people,"posts",posts,"marketplace",listings);
 }

 private LocalDateTime parse(String value){
  try{return LocalDateTime.parse(value);}catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Use ISO local date-time, e.g. 2026-12-20T18:00:00");}
 }
}
