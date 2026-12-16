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

@RestController
@RequestMapping("/api/stories")
public class StoryController {
    private final JdbcTemplate db;
    public StoryController(JdbcTemplate db) { this.db = db; }

    private long me(HttpServletRequest req) {
        String header = req.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer "))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var ids = db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",
                (rs, row) -> rs.getLong(1), AuthController.hash(header.substring(7).trim()), LocalDateTime.now());
        if (ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return ids.get(0);
    }

    public record CreateStory(@NotBlank @Size(max=36) String mediaId,
                              @Size(max=300) String caption) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> create(@Valid @RequestBody CreateStory body, HttpServletRequest req) {
        long uid = me(req);
        Integer owned = db.queryForObject(
                "SELECT COUNT(*) FROM media_assets WHERE id=? AND user_id=? AND content_type IN ('image/jpeg','image/png','image/webp','video/mp4','video/webm','video/quicktime','video/3gpp','video/x-matroska','video/x-msvideo')",
                Integer.class, body.mediaId(), uid);
        if (owned == null || owned == 0)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Upload a photo or video to your account first");
        Integer used = db.queryForObject("SELECT COUNT(*) FROM stories WHERE media_id=?", Integer.class, body.mediaId());
        if (used != null && used > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This upload is already used by a story");
        String caption = body.caption() == null ? "" : body.caption().trim();
        LocalDateTime now = LocalDateTime.now();
        // RAVIKO stories stay available until their owner deletes them.\n        LocalDateTime expiry = now.plusYears(100);
        db.update("INSERT INTO stories(user_id,media_id,caption,created_at,expires_at) VALUES(?,?,?,?,?)",
                uid, body.mediaId(), caption, now, expiry);
        Long id = db.queryForObject("SELECT MAX(id) FROM stories WHERE user_id=?", Long.class, uid);
        return Map.of("id", id, "mediaId", body.mediaId(), "caption", caption,
                "createdAt", now.toString(), "expiresAt", expiry.toString(), "expiresInHours", 876000);
    }

    @GetMapping
    public Map<String,Object> feed(HttpServletRequest req) {
        long uid = me(req);
        List<Map<String,Object>> items = db.queryForList(
                "SELECT s.id,s.user_id AS userId,u.name,s.media_id AS mediaId,ma.content_type AS mediaType,s.caption,s.created_at AS createdAt,s.expires_at AS expiresAt " +
                "FROM stories s JOIN users u ON u.id=s.user_id JOIN media_assets ma ON ma.id=s.media_id " +
                "WHERE (s.user_id=? OR EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=s.user_id)) " +
                "AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=s.user_id) OR (b.blocker_id=s.user_id AND b.blocked_id=?)) " +
                "ORDER BY s.created_at DESC,s.id DESC LIMIT 100", uid, uid, uid, uid);
        return Map.of("items", items);
    }

    @DeleteMapping("/{id}")
    public Map<String,Object> delete(@PathVariable long id, HttpServletRequest req) {
        long uid = me(req);
        int deleted = db.update("DELETE FROM stories WHERE id=? AND user_id=?", id, uid);
        if (deleted == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found");
        return Map.of("id", id, "deleted", true);
    }
}
