package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.sql.SQLException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/media")
public class MediaController {
 private static final Logger log = LoggerFactory.getLogger(MediaController.class);
 private static final Set<String> ALLOWED = Set.of("image/jpeg","image/png","image/webp","video/mp4","video/webm","video/quicktime","video/3gpp","video/x-matroska","video/x-msvideo");
 private final JdbcTemplate db;
 private final TransactionTemplate transactions;
 private final Path storage;
 public MediaController(JdbcTemplate db,PlatformTransactionManager transactionManager,@Value("${raviko.media-dir:./raviko-media}") String directory) throws IOException {
  this.db=db; this.transactions=new TransactionTemplate(transactionManager); this.storage=Paths.get(directory).toAbsolutePath().normalize(); Files.createDirectories(storage);
 }
 private boolean isConnectionFailure(Throwable error) {
  for(Throwable cause=error;cause!=null;cause=cause.getCause()) {
   if(cause instanceof SQLException sql) {
    String state=sql.getSQLState();
    if(state!=null && state.startsWith("08")) return true;
   }
  }
  return false;
 }
 private void saveMediaWithRetry(String id,long uid,String original,String type,String stored,byte[] payload) {
  RuntimeException last=null;
  // Render's free PostgreSQL instance can briefly reject connections while recovering.
  // Retry only connection-class failures; every attempt gets a fresh transaction.
  final int maxAttempts=6;
  for(int attempt=1;attempt<=maxAttempts;attempt++) {
   try {
    transactions.executeWithoutResult(status -> {
     db.update("INSERT INTO media_assets(id,user_id,original_name,content_type,storage_name) VALUES(?,?,?,?,?)",id,uid,original,type,stored);
     // Store new media in PostgreSQL so uploads survive free web-service restarts.
     db.update("INSERT INTO media_content(media_id,content) VALUES(?,?)",id,payload);
    });
    return;
   } catch(RuntimeException ex) {
    last=ex;
    if(!isConnectionFailure(ex) || attempt==maxAttempts) throw ex;
    long delayMs=Math.min(1000L << (attempt-1),10000L);
    log.warn("Media database connection failed; retry {}/{} in {} ms",attempt,maxAttempts,delayMs);
    try { Thread.sleep(delayMs); }
    catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); throw ex; }
   }
  }
  if(last!=null) throw last;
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
  String stage="authentication";
  long uploadSize=file==null?-1:file.getSize();
  String uploadName=file==null?null:file.getOriginalFilename();
  String requestContentType=file==null?null:file.getContentType();
  try {
   long uid=me(req);
  stage="file-validation";
   if(file==null||file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a file");
   if(file.getSize()>100L*1024*1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"Maximum upload size is 100 MB");
   stage="read-upload-bytes";
  byte[] payload=file.getBytes();
   String type=file.getContentType()==null?"":file.getContentType().toLowerCase(java.util.Locale.ROOT).split(";")[0].trim();
   if("image/jpg".equals(type)) type="image/jpeg";
   // Normalize common Android/gallery MIME aliases without changing the uploaded bytes.
   if("video/x-m4v".equals(type) || "video/m4v".equals(type)) type="video/mp4";
   if("video/x-quicktime".equals(type)) type="video/quicktime";
   if("video/x-webm".equals(type)) type="video/webm";
   // Android document providers sometimes report application/octet-stream or a generic
   // MIME even when the selected file is a standard image/video. Detect the container
   // from its signature so valid uploads are not rejected with HTTP 415.
   if(payload.length>=3 && (payload[0]&0xff)==0xff && (payload[1]&0xff)==0xd8 && (payload[2]&0xff)==0xff) type="image/jpeg";
   else if(payload.length>=8 && (payload[0]&0xff)==0x89 && payload[1]=='P' && payload[2]=='N' && payload[3]=='G') type="image/png";
   else if(payload.length>=12 && payload[0]=='R' && payload[1]=='I' && payload[2]=='F' && payload[3]=='F'
       && payload[8]=='W' && payload[9]=='E' && payload[10]=='B' && payload[11]=='P') type="image/webp";
   else if(payload.length>=12 && payload[4]=='f' && payload[5]=='t' && payload[6]=='y' && payload[7]=='p') {
    String brand=new String(payload,8,4,java.nio.charset.StandardCharsets.US_ASCII).toLowerCase(java.util.Locale.ROOT);
    if(brand.startsWith("3g")) type="video/3gpp";
    else if("qt  ".equals(brand)) type="video/quicktime";
    else type="video/mp4";
   } else if(payload.length>=4 && (payload[0]&0xff)==0x1a && (payload[1]&0xff)==0x45
       && (payload[2]&0xff)==0xdf && (payload[3]&0xff)==0xa3) {
    String filename=file.getOriginalFilename()==null?"":file.getOriginalFilename().toLowerCase(java.util.Locale.ROOT);
    type=filename.endsWith(".mkv") || "video/x-matroska".equals(type) ? "video/x-matroska" : "video/webm";
   } else if(payload.length>=12 && payload[0]=='R' && payload[1]=='I' && payload[2]=='F' && payload[3]=='F'
       && payload[8]=='A' && payload[9]=='V' && payload[10]=='I') type="video/x-msvideo";
   stage="media-type-validation";
  if(!ALLOWED.contains(type)) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"Unsupported media type: "+type);
   String id=UUID.randomUUID().toString();
   String suffix=switch(type){case "image/jpeg"->".jpg";case "image/png"->".png";case "image/webp"->".webp";case "video/mp4"->".mp4";case "video/webm"->".webm";case "video/quicktime"->".mov";case "video/3gpp"->".3gp";case "video/x-matroska"->".mkv";case "video/x-msvideo"->".avi";default->throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);};
   String stored=id+suffix;
   Path target=storage.resolve(stored).normalize();
   if(!target.getParent().equals(storage)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
   String original=StringUtils.cleanPath(file.getOriginalFilename()==null?"upload":file.getOriginalFilename());
   if(original.length()>255) original=original.substring(original.length()-255);
   stage="database-persistence";
  saveMediaWithRetry(id,uid,original,type,stored,payload);
   return Map.of("id",id,"contentType",type,"size",file.getSize(),"url","/api/media/"+id);
 
  } catch(IOException | RuntimeException ex) {
   // Emit a compact single-line root-cause diagnostic so Render log search can
   // expose database failures even when multiline stack traces are collapsed.
   Throwable root=ex;
   while(root.getCause()!=null && root.getCause()!=root) root=root.getCause();
   if(root instanceof SQLException sql) {
    log.error("Media upload diagnostic: stage={}, rootType={}, rootMessage={}, sqlState={}, vendorCode={}",
      stage,root.getClass().getSimpleName(),root.getMessage(),sql.getSQLState(),sql.getErrorCode());
   } else {
    log.error("Media upload diagnostic: stage={}, rootType={}, rootMessage={}",
      stage,root.getClass().getSimpleName(),root.getMessage());
   }
   log.error("Media upload failed: stage={}, fileName={}, sizeBytes={}, requestContentType={}",stage,uploadName,uploadSize,requestContentType,ex);
   throw ex;
  }
 }
 @GetMapping("/mine")
 public Map<String,Object> myVideos(HttpServletRequest req) {
  long uid=me(req);
  var items=db.queryForList(
    "SELECT id,original_name,content_type,created_at FROM media_assets WHERE user_id=? AND content_type LIKE 'video/%' ORDER BY created_at DESC",
    uid);
  return Map.of("items",items);
 }
 @DeleteMapping("/{id}")
 public Map<String,Object> deleteOwnMedia(@PathVariable String id,HttpServletRequest req) {
  long uid=me(req);
  Integer owned=db.queryForObject("SELECT COUNT(*) FROM media_assets WHERE id=? AND user_id=?",Integer.class,id,uid);
  if(owned==null || owned==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Your media was not found");
  transactions.executeWithoutResult(status -> {
   db.update("DELETE FROM post_media WHERE media_id=?",id);
   // media_content is removed by its ON DELETE CASCADE foreign key.
   db.update("DELETE FROM media_assets WHERE id=? AND user_id=?",id,uid);
  });
  return Map.of("id",id,"deleted",true);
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
   Integer profilePhotoAllowed=db.queryForObject("SELECT COUNT(*) FROM user_profiles up LEFT JOIN profile_settings ps ON ps.user_id=up.user_id WHERE up.avatar_url=? AND (COALESCE(ps.visibility,'public')='public' OR (COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=up.user_id))) AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=up.user_id) OR (b.blocker_id=up.user_id AND b.blocked_id=?))",Integer.class,"/api/media/"+id,uid,uid,uid);
   if((allowed==null || allowed==0) && (profilePhotoAllowed==null || profilePhotoAllowed==0))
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
