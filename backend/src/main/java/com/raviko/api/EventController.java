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
@RequestMapping("/api/events")
public class EventController {
    private final JdbcTemplate db;
    public EventController(JdbcTemplate db) { this.db=db; }
    private long me(HttpServletRequest req) {
        String h=req.getHeader("Authorization");
        if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",
                (rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
        if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return ids.get(0);
    }
    public record EventInput(@NotBlank @Size(max=120) String title,
            @Size(max=2000) String description,@Size(max=180) String venue,
            @Size(max=100) String city,@NotBlank String startsAt,
            String endsAt,@Size(max=16) String visibility) {}
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> create(@Valid @RequestBody EventInput b,HttpServletRequest req) {
        long uid=me(req); LocalDateTime start=parse(b.startsAt()),end=b.endsAt()==null||b.endsAt().isBlank()?null:parse(b.endsAt());
        if(end!=null&&!end.isAfter(start)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Event end must be after start");
        String visibility=b.visibility()==null||b.visibility().isBlank()?"public":b.visibility();
        if(!List.of("public","followers","private").contains(visibility)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid visibility");
        db.update("INSERT INTO events(host_id,title,description,venue,city,starts_at,ends_at,visibility) VALUES(?,?,?,?,?,?,?,?)",
                uid,b.title().trim(),b.description()==null?"":b.description().trim(),b.venue()==null?"":b.venue().trim(),
                b.city()==null?"":b.city().trim(),start,end,visibility);
        Long id=db.queryForObject("SELECT MAX(id) FROM events WHERE host_id=?",Long.class,uid);
        db.update("INSERT INTO event_attendees(event_id,user_id,response) VALUES(?,?,'going')",id,uid);
        return Map.of("id",id,"status","created","startsAt",start.toString());
    }
    private LocalDateTime parse(String value) {
        try{return LocalDateTime.parse(value);}
        catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Use date-time format YYYY-MM-DDTHH:MM:SS");}
    }
    @GetMapping
    public Map<String,Object> list(@RequestParam(defaultValue="upcoming") String range,
            @RequestParam(required=false) String city,HttpServletRequest req) {
        long uid=me(req); String place=city==null?"":city.trim();
        String dateClause="past".equalsIgnoreCase(range)?"e.starts_at<CURRENT_TIMESTAMP":"e.starts_at>=CURRENT_TIMESTAMP";
        List<Map<String,Object>> items=db.queryForList(
            "SELECT e.id,e.host_id AS hostId,u.name AS hostName,e.title,e.description,e.venue,e.city,e.starts_at AS startsAt,e.ends_at AS endsAt,e.visibility,"+
            "(SELECT COUNT(*) FROM event_attendees a WHERE a.event_id=e.id AND a.response='going') AS goingCount,"+
            "(SELECT COUNT(*) FROM event_attendees a WHERE a.event_id=e.id AND a.response='interested') AS interestedCount,"+
            "(SELECT response FROM event_attendees mine WHERE mine.event_id=e.id AND mine.user_id=?) AS myResponse "+
            "FROM events e JOIN users u ON u.id=e.host_id WHERE "+dateClause+" AND (?='' OR LOWER(e.city)=LOWER(?)) "+
            "AND (e.visibility='public' OR e.host_id=? OR (e.visibility='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=e.host_id))) "+
            "AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=e.host_id) OR (b.blocker_id=e.host_id AND b.blocked_id=?)) ORDER BY e.starts_at",
            uid,place,place,uid,uid,uid,uid);
        return Map.of("items",items);
    }
    public record RsvpInput(@NotBlank String response) {}
    @PutMapping("/{id}/rsvp")
    public Map<String,Object> rsvp(@PathVariable long id,@Valid @RequestBody RsvpInput b,HttpServletRequest req) {
        long uid=me(req);
        if(!List.of("going","interested","not_going").contains(b.response())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid RSVP response");
        Integer exists=db.queryForObject("SELECT COUNT(*) FROM events WHERE id=? AND (visibility='public' OR host_id=? OR (visibility='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=events.host_id)))",Integer.class,id,uid,uid);
        if(exists==null||exists==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Event not found");
        int updated=db.update("UPDATE event_attendees SET response=?,updated_at=? WHERE event_id=? AND user_id=?",b.response(),LocalDateTime.now(),id,uid);
        if(updated==0) db.update("INSERT INTO event_attendees(event_id,user_id,response) VALUES(?,?,?)",id,uid,b.response());
        return Map.of("eventId",id,"response",b.response());
    }
    @DeleteMapping("/{id}")
    public Map<String,Object> delete(@PathVariable long id,HttpServletRequest req) {
        long uid=me(req);
        Integer owned=db.queryForObject("SELECT COUNT(*) FROM events WHERE id=? AND host_id=?",Integer.class,id,uid);
        if(owned==null||owned==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Event not found");
        db.update("DELETE FROM event_attendees WHERE event_id=?",id);
        db.update("DELETE FROM events WHERE id=? AND host_id=?",id,uid);
        return Map.of("id",id,"deleted",true);
    }
}
