package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/media")
public class MediaController {
 private static final Set<String> ALLOWED = Set.of("image/jpeg","image/png","image/webp","video/mp4","video/webm","video/quicktime");
 private final JdbcTemplate db;
 private final Path storage;
 public MediaController(JdbcTemplate db,@Value("${raviko.media-dir:./raviko-media}") String directory) throws IOException {
  this.db=db; this.storage=Paths.get(directory).toAbsolutePath().normalize(); Files.createDirectories(storage);
 }
 private long me(HttpServletRequest req) {
  String h=req.getHeader("Authorization");
  if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",(rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
  if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  return ids.get(0);
 }
 @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
 @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> upload(@RequestPart("file") MultipartFile file,HttpServletRequest req) throws IOException {
  long uid=me(req);
  if(file==null||file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a file");
  if(file.getSize()>25L*1024*1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"Maximum upload size is 25 MB");
  byte[] payload=file.getBytes();
  String type=file.getContentType()==null?"":file.getContentType().toLowerCase(java.util.Locale.ROOT).split(";")[0].trim();
  if("image/jpg".equals(type)) type="image/jpeg";
  // Some Android content providers label real JPEG/PNG/WEBP photos as octet-stream.
  // Verify their file signatures before accepting and store them with the detected MIME.
  if(!ALLOWED.contains(type)) {
   if(payload.length>=3 && (payload[0]&0xff)==0xff && (payload[1]&0xff)==0xd8 && (payload[2]&0xff)==0xff) type="image/jpeg";
   else if(payload.length>=8 && (payload[0]&0xff)==0x89 && payload[1]=='P' && payload[2]=='N' && payload[3]=='G') type="image/png";
   else if(payload.length>=12 && payload[0]=='R' && payload[1]=='I' && payload[2]=='F' && payload[3]=='F'
       && payload[8]=='W' && payload[9]=='E' && payload[10]=='B' && payload[11]=='P') type="image/webp";
  }
  if(!ALLOWED.contains(type)) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"Unsupported media type: "+type);
  String id=UUID.randomUUID().toString();
  String suffix=switch(type){case "image/jpeg"->".jpg";case "image/png"->".png";case "image/webp"->".webp";case "video/mp4"->".mp4";case "video/webm"->".webm";case "video/quicktime"->".mov";default->throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);};
  String stored=id+suffix;
  Path target=storage.resolve(stored).normalize();
  if(!target.getParent().equals(storage)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
  Files.write(target,payload,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
  String original=StringUtils.cleanPath(file.getOriginalFilename()==null?"upload":file.getOriginalFilename());
  if(original.length()>255) original=original.substring(original.length()-255);
  try {
   db.update("INSERT INTO media_assets(id,user_id,original_name,content_type,storage_name) VALUES(?,?,?,?,?)",id,uid,original,type,stored);
  } catch(Exception ex) {
   Files.deleteIfExists(target); throw ex;
  }
  return Map.of("id",id,"contentType",type,"size",file.getSize(),"url","/api/media/"+id);
 }
 @GetMapping("/{id}")
 public ResponseEntity<Resource> download(@PathVariable String id,HttpServletRequest req) {
  long uid=me(req);
  var rows=db.query("SELECT ma.storage_name,ma.content_type,ma.original_name,ma.user_id FROM media_assets ma WHERE ma.id=?",(rs,n)->new Object[]{rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4)},id);
  if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Media not found");
  Object[] asset=rows.get(0);
  long owner=(Long)asset[3];
  if(owner!=uid) {
   Integer allowed=db.queryForObject("SELECT COUNT(*) FROM post_media pm JOIN posts p ON p.id=pm.post_id LEFT JOIN profile_settings ps ON ps.user_id=p.user_id WHERE pm.media_id=? AND (COALESCE(ps.visibility,'public')='public' OR (COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=p.user_id))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=p.user_id) OR (b.blocker_id=p.user_id AND b.blocked_id=?))",Integer.class,id,uid,uid,uid);
   Integer profilePhotoAllowed=db.queryForObject("SELECT COUNT(*) FROM user_profiles up LEFT JOIN profile_settings ps ON ps.user_id=up.user_id WHERE up.avatar_url=? AND (COALESCE(ps.visibility,'public')='public' OR (COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=up.user_id))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=up.user_id) OR (b.blocker_id=up.user_id AND b.blocked_id=?))",Integer.class,"/api/media/"+id,uid,uid,uid);
   if((allowed==null || allowed==0) && (profilePhotoAllowed==null || profilePhotoAllowed==0))
    throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Media not found");
  }
  Path file=storage.resolve((String)asset[0]).normalize();
  if(!file.getParent().equals(storage)||!Files.isRegularFile(file)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Media not found");
  Resource resource=new FileSystemResource(file);
  return ResponseEntity.ok().contentType(MediaType.parseMediaType((String)asset[1]))
    .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.inline().filename((String)asset[2]).build().toString())
    .header(HttpHeaders.CACHE_CONTROL,"private, no-store").body(resource);
 }
}
