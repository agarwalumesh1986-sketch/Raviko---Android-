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
@RequestMapping("/api/marketplace")
public class MarketplaceController {
    private final JdbcTemplate db;
    public MarketplaceController(JdbcTemplate db) { this.db=db; }
    private long me(HttpServletRequest req) {
        String h=req.getHeader("Authorization");
        if(h==null||!h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var ids=db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",
                (rs,n)->rs.getLong(1),AuthController.hash(h.substring(7).trim()),LocalDateTime.now());
        if(ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return ids.get(0);
    }
    public record ListingInput(@NotBlank @Size(max=120) String title,
            @Size(max=2000) String description, @NotNull Long priceMinor,
            @Size(max=60) String category, @Size(max=100) String city,
            @Size(max=36) String mediaId) {}
    @PostMapping("/listings") @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> create(@Valid @RequestBody ListingInput b,HttpServletRequest req) {
        long uid=me(req);
        if(b.priceMinor()<0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Price cannot be negative");
        if(b.mediaId()!=null&&!b.mediaId().isBlank()) {
            Integer owned=db.queryForObject("SELECT COUNT(*) FROM media_assets WHERE id=? AND user_id=? AND content_type LIKE 'image/%'",Integer.class,b.mediaId(),uid);
            if(owned==null||owned==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Listing photo must be uploaded by you");
        }
        db.update("INSERT INTO marketplace_listings(seller_id,title,description,price_minor,category,city,media_id) VALUES(?,?,?,?,?,?,?)",
                uid,b.title().trim(),b.description()==null?"":b.description().trim(),b.priceMinor(),
                b.category()==null||b.category().isBlank()?"other":b.category().trim(),
                b.city()==null?"":b.city().trim(),b.mediaId());
        Long id=db.queryForObject("SELECT MAX(id) FROM marketplace_listings WHERE seller_id=?",Long.class,uid);
        return Map.of("id",id,"status","active");
    }
    @GetMapping("/listings")
    public Map<String,Object> list(@RequestParam(required=false) String q,
            @RequestParam(required=false) String city,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size,HttpServletRequest req) {
        long uid=me(req); int limit=Math.max(1,Math.min(size,50)), offset=Math.max(0,page)*limit;
        String term=q==null?"":q.trim(), place=city==null?"":city.trim();
        List<Map<String,Object>> items=db.queryForList(
            "SELECT l.id,l.seller_id AS sellerId,u.name AS sellerName,l.title,l.description,l.price_minor AS priceMinor,l.currency,l.category,l.city,l.media_id AS mediaId,l.status,l.created_at AS createdAt " +
            "FROM marketplace_listings l JOIN users u ON u.id=l.seller_id WHERE l.status='active' " +
            "AND (?='' OR LOWER(l.title) LIKE LOWER(?) OR LOWER(l.description) LIKE LOWER(?) OR LOWER(l.category) LIKE LOWER(?)) " +
            "AND (?='' OR LOWER(l.city)=LOWER(?)) " +
            "AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=l.seller_id) OR (b.blocker_id=l.seller_id AND b.blocked_id=?)) " +
            "ORDER BY l.created_at DESC LIMIT ? OFFSET ?",
            term,"%"+term+"%","%"+term+"%","%"+term+"%",place,place,uid,uid,limit,offset);
        return Map.of("items",items,"page",Math.max(0,page),"size",limit);
    }
    @GetMapping("/mine")
    public List<Map<String,Object>> mine(HttpServletRequest req) {
        long uid=me(req);
        return db.queryForList("SELECT id,title,description,price_minor AS priceMinor,currency,category,city,media_id AS mediaId,status,created_at AS createdAt FROM marketplace_listings WHERE seller_id=? ORDER BY created_at DESC",uid);
    }
    public record StatusInput(@NotBlank String status) {}
    @PatchMapping("/listings/{id}/status")
    public Map<String,Object> status(@PathVariable long id,@Valid @RequestBody StatusInput b,HttpServletRequest req) {
        long uid=me(req);
        if(!List.of("active","sold","hidden").contains(b.status())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid listing status");
        int n=db.update("UPDATE marketplace_listings SET status=?,updated_at=? WHERE id=? AND seller_id=?",b.status(),LocalDateTime.now(),id,uid);
        if(n==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Listing not found");
        return Map.of("id",id,"status",b.status());
    }
    public record InterestInput(@Size(max=500) String message) {}
    @PostMapping("/listings/{id}/interest")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> interest(@PathVariable long id,@RequestBody(required=false) InterestInput b,HttpServletRequest req) {
        long uid=me(req);
        var rows=db.query("SELECT seller_id FROM marketplace_listings WHERE id=? AND status='active'",(rs,n)->rs.getLong(1),id);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Active listing not found");
        long seller=rows.get(0); if(seller==uid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"You cannot contact yourself");
        Integer blocked=db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",Integer.class,uid,seller,seller,uid);
        if(blocked!=null&&blocked>0) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String message=b==null||b.message()==null?"":b.message().trim();
        int updated=db.update("UPDATE marketplace_interests SET message=?,created_at=? WHERE listing_id=? AND buyer_id=?",message,LocalDateTime.now(),id,uid);
        if(updated==0) db.update("INSERT INTO marketplace_interests(listing_id,buyer_id,message) VALUES(?,?,?)",id,uid,message);
        db.update("INSERT INTO notifications(user_id,actor_id,type,reference_id,message) VALUES(?,?,'market_interest',?,'A buyer is interested in your listing')",seller,uid,id);
        return Map.of("listingId",id,"sent",true);
    }
    @GetMapping("/listings/{id}/interests")
    public List<Map<String,Object>> interests(@PathVariable long id,HttpServletRequest req) {
        long uid=me(req);
        Integer own=db.queryForObject("SELECT COUNT(*) FROM marketplace_listings WHERE id=? AND seller_id=?",Integer.class,id,uid);
        if(own==null||own==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return db.queryForList("SELECT i.id,i.buyer_id AS buyerId,u.name AS buyerName,i.message,i.created_at AS createdAt FROM marketplace_interests i JOIN users u ON u.id=i.buyer_id WHERE i.listing_id=? ORDER BY i.created_at DESC",id);
    }
}
