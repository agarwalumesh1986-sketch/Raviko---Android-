package com.raviko.api;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class AuthController {
 private final JdbcTemplate db;
 private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
 public AuthController(JdbcTemplate db) { this.db = db; }
 public record RegisterRequest(@Size(max=80) String name, @Size(max=60) String firstName, @Size(max=60) String lastName, @jakarta.validation.constraints.Pattern(regexp="[6-9][0-9]{9}") String mobile, @Size(max=500) String address, @Email @NotBlank @Size(max=190) String email, @NotBlank @Size(min=8,max=72) String password) {}
 public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {}
 @GetMapping("/health") public org.springframework.http.ResponseEntity<Map<String,String>> health() {\n  try { db.queryForObject("SELECT 1", Integer.class); return org.springframework.http.ResponseEntity.ok(Map.of("status","ok","service","raviko-api","database","ok")); }\n  catch (Exception ex) { return org.springframework.http.ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("status","degraded","service","raviko-api","database","unavailable")); }\n }
 @PostMapping("/auth/register") @ResponseStatus(HttpStatus.CREATED) @Transactional
 public Map<String,Object> register(@Valid @RequestBody RegisterRequest req) {
  String email=req.email().trim().toLowerCase();
  String first=req.firstName()==null?"":req.firstName().trim();
  String last=req.lastName()==null?"":req.lastName().trim();
  String legacy=req.name()==null?"":req.name().trim();
  boolean hasContact=req.mobile()!=null || req.address()!=null || !first.isEmpty() || !last.isEmpty();
  if(hasContact && (first.isEmpty() || last.isEmpty() || req.mobile()==null || req.address()==null || req.address().isBlank()))
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Complete first name, surname, mobile and address");
  String fullName=hasContact?first+" "+last:legacy;
  if(fullName.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Name is required");
  if (db.queryForObject("SELECT COUNT(*) FROM users WHERE email=?", Integer.class, email)>0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Email already registered");
  if (hasContact && db.queryForObject("SELECT COUNT(*) FROM user_contact_details WHERE mobile=?", Integer.class, req.mobile().trim())>0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Mobile number already registered");
  db.update("INSERT INTO users(name,email,password_hash) VALUES(?,?,?)",fullName,email,encoder.encode(req.password()));
  long id=db.queryForObject("SELECT id FROM users WHERE email=?",Long.class,email);
  if(hasContact) db.update("INSERT INTO user_contact_details(user_id,first_name,last_name,mobile,address) VALUES(?,?,?,?,?)",id,first,last,req.mobile().trim(),req.address().trim());
  return issueSession(id,fullName,email);
 }
 @PostMapping("/auth/login")
 public Map<String,Object> login(@Valid @RequestBody LoginRequest req) {
  String email=req.email().trim().toLowerCase();
  var rows=db.query("SELECT id,name,email,password_hash FROM users WHERE email=?", (rs,n)->new Object[]{rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4)},email);
  if(rows.isEmpty() || !encoder.matches(req.password(),(String)rows.get(0)[3])) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid email or password");
  return issueSession((Long)rows.get(0)[0],(String)rows.get(0)[1],(String)rows.get(0)[2]);
 }
 @PostMapping("/auth/logout")
 public Map<String,String> logout(@RequestHeader(value="Authorization",required=false) String header) {
  if(header==null || !header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  db.update("DELETE FROM sessions WHERE token_hash=?",hash(header.substring(7).trim()));
  return Map.of("status","logged_out");
 }
 private Map<String,Object> issueSession(long id,String name,String email) {
  String token=UUID.randomUUID().toString()+UUID.randomUUID();
  db.update("INSERT INTO sessions(token_hash,user_id,expires_at) VALUES(?,?,?)",hash(token),id,LocalDateTime.now().plusDays(30));
  return Map.of("token",token,"tokenType","Bearer","expiresInDays",30,"user",Map.of("id",id,"name",name,"email",email));
 }
 static String hash(String token) {
  try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
  catch(Exception e) { throw new IllegalStateException(e); }
 }
}