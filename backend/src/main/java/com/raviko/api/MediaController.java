package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/media")
public class MediaController {
 private static final Set<String> ALLOWED = Set.of("image/jpeg","image/png","image/webp","video/mp4","video/webm","video/quicktime","video/3gpp","video/x-matroska","video/x-msvideo");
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
  if(file.getSize()>100L*1024*1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"Maximum upload size is 100 MB");
  // Inspect only the container signature; avoid allocating a second full-size video byte array.
  byte[] signature;
  try(InputStream input=file.getInputStream()){ signature=input.readNBytes(12); }
  String type=file.getContentType()==null?"":file.getContentType().toLowerCase(java.util.Locale.ROOT).split(";")[0].trim();
  if("image/jpg".equals(type)) type="image/jpeg";
  if("video/x-m4v".equals(type) || "video/m4v".equals(type)) type="video/mp4";
  if("video/x-quicktime".equals(type)) type="video/quicktime";
  if("video/x-webm".equals(type)) type="video/webm";
  // Detect common gallery MIME aliases from a short file signature.
  if(signature.length>=3 && (signature[0]&0xff)==0xff && (signature[1]&0xff)==0xd8 && (signature[2]&0xff)==0xff) type="image/jpeg";
  else if(signature.length>=8 && (signature[0]&0xff)==0x89 && signature[1]=='P' && signature[2]=='N' && signature[3]=='G') type="image/png";
  else if(signature.length>=12 && signature[0]=='R' && signature[1]=='I' && signature[2]=='F' && signature[3]=='F'
      && signature[8]=='W' && signature[9]=='E' && signature[10]=='B' && signature[11]=='P') type="image/webp";
  else if(signature.length>=12 && signature[4]=='f' && signature[5]=='t' && signature[6]=='y' && signature[7]=='p') {
   String brand=new String(signature,8,4,java.nio.charset.StandardCharsets.US_ASCII).toLowerCase(java.util.Locale.ROOT);
   if(brand.startsWith("3g")) type="video/3gpp";
   else if("qt  ".equals(brand)) type="video/quicktime";
   else type="video/mp4";
  } else if(signature.length>=4 && (signature[0]&0xff)==0x1a && (signature[1]&0xff)==0x45
      && (signature[2]&0xff)==0xdf && (signature[3]&0xff)==0xa3) {
   String filename=file.getOriginalFilename()==null?"":file.getOriginalFilename().toLowerCase(java.util.Locale.ROOT);
   type=filename.endsWith(".mkv") || "video/x-matroska".equals(type) ? "video/x-matroska" : "video/webm";
  } else if(signature.length>=12 && signature[0]=='R' && signature[1]=='I' && signature[2]=='F' && signature[3]=='F'
      && signature[8]=='A' && signature[9]=='V' && signature[10]=='I') type="video/x-msvideo";
  if(!ALLOWED.contains(type)) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"Unsupported media type: "+type);
  String id=UUID.randomUUID().toString();
  String suffix=switch(type){case "image/jpeg"->".jpg";case "image/png"->".png";case "image/webp"->".webp";case "video/mp4"->".mp4";case "video/webm"->".webm";case "video/quicktime"->".mov";case "video/3gpp"->".3gp";case "video/x-matroska"->".mkv";case "video/x-msvideo"->".avi";default->throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);};
  String stored=id+suffix;
  Path target=storage.resolve(stored).normalize();
  if(!target.getParent().equals(storage)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
  String original=StringUtils.cleanPath(file.getOriginalFilename()==null?"upload":file.getOriginalFilename());
  if(original.length()>255) original=original.substring(original.length()-255);
  try {
   db.update("INSERT INTO media_assets(id,user_id,original_name,content_type,storage_name) VALUES(?,?,?,?,?)",id,uid,original,type,stored);
   // Store new media in PostgreSQL so uploads survive free web-service restarts.
   // Stream media into PostgreSQL rather than creating another in-memory copy of the whole video.
   try(InputStream mediaStream=file.getInputStream()) {
    db.update(connection -> {
     var statement=connection.prepareStatement("INSERT INTO media_content(media_id,content) VALUES(?,?)");
     statement.setString(1,id);
     statement.setBinaryStream(2,mediaStream,file.getSize());
     return statement;
    });
   }
  } catch(Exception ex) {
   db.update("DELETE FROM media_assets WHERE id=?",id);
   throw ex;
  }
  return Map.of("id",id,"contentType",type,"size",file.getSize(),"url","/api/media/"+id);
 }
 @GetMapping("/{id}")
 public ResponseEntity<Resource> download(@PathVariable String id,HttpServletRequest req) {
  long uid=me(req);
  var rows=db.query("SELECT ma.storage_name,ma.content_type,ma.original_name,ma.user_id,mc.content FROM media_assets ma LEFT JOIN media_content mc ON mc.media_id=ma.id WHERE ma.id=?",(rs,n)->new Object[]{rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getBytes(5)},id);
  if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Media not found");
  Object[] asset=rows.get(0);
  long owner=(Long)asset[3];
  if(owner!=uid) {
   Integer allowed=db.queryForObject("SELECT COUNT(*) FROM post_media pm JOIN posts p ON p.id=pm.post_id LEFT JOIN profile_settings ps ON ps.user_id=p.user_id WHERE pm.media_id=? AND (COALESCE(ps.visibility,'public')='public' OR (COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=p.user_id))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=p.user_id) OR (b.blocker_id=p.user_id AND b.blocked_id=?))",Integer.class,id,uid,uid,uid);
   Integer storyMediaAllowed=db.queryForObject("SELECT COUNT(*) FROM stories s JOIN media_assets ma ON ma.id=s.media_id WHERE s.media_id=? AND s.expires_at>CURRENT_TIMESTAMP AND (s.user_id=? OR EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=s.user_id)) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=s.user_id) OR (b.blocker_id=s.user_id AND b.blocked_id=?))",Integer.class,id,uid,uid,uid,uid);
   Integer profilePhotoAllowed=db.queryForObject("SELECT COUNT(*) FROM user_profiles up LEFT JOIN profile_settings ps ON ps.user_id=up.user_id WHERE up.avatar_url=? AND (COALESCE(ps.visibility,'public')='public' OR (COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=up.user_id))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=up.user_id) OR (b.blocker_id=up.user_id AND b.blocked_id=?))",Integer.class,"/api/media/"+id,uid,uid,uid);
   if((allowed==null || allowed==0) && (profilePhotoAllowed==null || profilePhotoAllowed==0) && (storyMediaAllowed==null || storyMediaAllowed==0))
    throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Media not found");
  }
  Resource resource;
  byte[] storedBytes=(byte[])asset[4];
  if(storedBytes!=null) {
   resource=new ByteArrayResource(storedBytes);
  } else {
   // Backward compatibility for media uploaded by older app versions to local disk.
   Path file=storage.resolve((String)asset[0]).normalize();
   if(!file.getParent().equals(storage)||!Files.isRegularFile(file)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Media not found");
   resource=new FileSystemResource(file);
  }
  return ResponseEntity.ok().contentType(MediaType.parseMediaType((String)asset[1]))
    .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.inline().filename((String)asset[2]).build().toString())
    .header(HttpHeaders.CACHE_CONTROL,"private, no-store").body(resource);
 }
}
