package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/posts/{postId}/watch")
public class WatchTimeController {
    private final JdbcTemplate db;
    public WatchTimeController(JdbcTemplate db) { this.db = db; }

    private long userId(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var ids = db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",
            (rs,n) -> rs.getLong(1), AuthController.hash(header.substring(7).trim()), LocalDateTime.now());
        if (ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return ids.get(0);
    }

    private void checkPost(long postId, long viewer) {
        Long owner = db.query("SELECT user_id FROM posts WHERE id=?", (rs,n) -> rs.getLong(1), postId)
            .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (owner == viewer) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Own-post watch time is not counted");
        Integer blocked = db.queryForObject("SELECT COUNT(*) FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)",
            Integer.class, viewer, owner, owner, viewer);
        if (blocked != null && blocked > 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String visibility = db.query("SELECT visibility FROM profile_settings WHERE user_id=?",
            (rs,n) -> rs.getString(1), owner).stream().findFirst().orElse("public");
        if ("private".equals(visibility)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if ("followers".equals(visibility)) {
            Integer follows = db.queryForObject("SELECT COUNT(*) FROM follows WHERE follower_id=? AND followed_id=?",
                Integer.class, viewer, owner);
            if (follows == null || follows == 0) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    @PostMapping("/start")
    public Map<String,Object> start(@PathVariable long postId, HttpServletRequest request) {
        long viewer = userId(request);
        checkPost(postId, viewer);
        LocalDateTime now = LocalDateTime.now();
        db.update("UPDATE post_watch_sessions SET active=FALSE WHERE viewer_id=? AND post_id=? AND active=TRUE AND last_heartbeat_at<?",
            viewer, postId, now.minusMinutes(5));
        Integer active = db.queryForObject("SELECT COUNT(*) FROM post_watch_sessions WHERE viewer_id=? AND active=TRUE", Integer.class, viewer);
        if (active != null && active >= 5) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many active watch sessions");
        String id = UUID.randomUUID().toString();
        db.update("INSERT INTO post_watch_sessions(session_id,post_id,viewer_id,last_heartbeat_at) VALUES(?,?,?,?)",
            id, postId, viewer, now);
        return Map.of("sessionId", id, "heartbeatSeconds", 10, "qualificationSeconds", 30);
    }

    @PostMapping("/heartbeat")
    public Map<String,Object> heartbeat(@PathVariable long postId, @RequestBody Map<String,String> body,
                                        HttpServletRequest request) {
        long viewer = userId(request);
        checkPost(postId, viewer);
        String sessionId = body.getOrDefault("sessionId", "");
        var rows = db.query("SELECT last_heartbeat_at,watched_seconds,active FROM post_watch_sessions WHERE session_id=? AND post_id=? AND viewer_id=?",
            (rs,n) -> new Object[]{rs.getTimestamp(1).toLocalDateTime(), rs.getLong(2), rs.getBoolean(3)},
            sessionId, postId, viewer);
        if (rows.isEmpty() || !Boolean.TRUE.equals(rows.get(0)[2]))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Watch session not found");
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime last = (LocalDateTime) rows.get(0)[0];
        long total = (Long) rows.get(0)[1];
        long elapsed = java.time.Duration.between(last, now).getSeconds();
        long accepted = elapsed >= 5 && elapsed <= 20 ? elapsed : 0;
        total += accepted;
        boolean qualified = total >= 30;
        db.update("UPDATE post_watch_sessions SET last_heartbeat_at=?,watched_seconds=?,qualified=? WHERE session_id=?",
            now, total, qualified, sessionId);
        boolean newlyQualified = false;
        if (qualified) {
            java.sql.Date today = java.sql.Date.valueOf(java.time.LocalDate.now());
            Integer prior = db.queryForObject("SELECT COUNT(*) FROM post_daily_qualified_views WHERE post_id=? AND viewer_id=? AND view_date=?",
                Integer.class, postId, viewer, today);
            newlyQualified = prior == null || prior == 0;
            if (newlyQualified) db.update("INSERT INTO post_daily_qualified_views(post_id,viewer_id,view_date) VALUES(?,?,?)",
                postId, viewer, today);
        }
        return Map.of("sessionId", sessionId, "acceptedSeconds", accepted, "watchedSeconds", total,
            "qualified", qualified, "newlyQualifiedDailyView", newlyQualified, "serverTimed", true);
    }

    @PostMapping("/stop")
    public Map<String,Object> stop(@PathVariable long postId, @RequestBody Map<String,String> body,
                                   HttpServletRequest request) {
        long viewer = userId(request);
        String sessionId = body.getOrDefault("sessionId", "");
        int changed = db.update("UPDATE post_watch_sessions SET active=FALSE WHERE session_id=? AND post_id=? AND viewer_id=?",
            sessionId, postId, viewer);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Watch session not found");
        return Map.of("stopped", true);
    }
}
