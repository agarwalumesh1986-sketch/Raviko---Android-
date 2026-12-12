package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/creator")
public class CreatorController {
    private final JdbcTemplate db;
    public CreatorController(JdbcTemplate db) { this.db = db; }

    private long userId(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var ids = db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",
            (rs, n) -> rs.getLong(1), AuthController.hash(header.substring(7).trim()), LocalDateTime.now());
        if (ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return ids.get(0);
    }

    private void ensureCreatorProfile(long uid) {
        db.update("INSERT INTO creator_profiles(user_id) SELECT ? WHERE NOT EXISTS (SELECT 1 FROM creator_profiles WHERE user_id=?)", uid, uid);
    }

    @PostMapping("/enable")
    public Map<String,Object> enableCreatorMode(HttpServletRequest request) {
        long uid = userId(request);
        ensureCreatorProfile(uid);
        db.update("UPDATE creator_profiles SET creator_mode=TRUE, updated_at=? WHERE user_id=?", LocalDateTime.now(), uid);
        return Map.of("creatorMode", true, "monetizationStatus", "not_launched",
            "message", "Creator mode enabled. Monetization is not live yet.");
    }

    @GetMapping("/dashboard")
    public Map<String,Object> dashboard(HttpServletRequest request) {
        long uid = userId(request);
        ensureCreatorProfile(uid);
        Map<String,Object> profile = db.queryForMap(
            "SELECT creator_mode AS creatorMode, monetization_status AS monetizationStatus FROM creator_profiles WHERE user_id=?", uid);
        Integer posts = db.queryForObject("SELECT COUNT(*) FROM posts WHERE user_id=?", Integer.class, uid);
        Integer followers = db.queryForObject("SELECT COUNT(*) FROM follows WHERE followed_id=?", Integer.class, uid);
        Integer following = db.queryForObject("SELECT COUNT(*) FROM follows WHERE follower_id=?", Integer.class, uid);
        Integer likes = db.queryForObject("SELECT COUNT(*) FROM post_reactions r JOIN posts p ON p.id=r.post_id WHERE p.user_id=?", Integer.class, uid);
        Integer comments = db.queryForObject("SELECT COUNT(*) FROM comments c JOIN posts p ON p.id=c.post_id WHERE p.user_id=?", Integer.class, uid);
        Integer views = db.queryForObject("SELECT COUNT(*) FROM post_daily_views v JOIN posts p ON p.id=v.post_id WHERE p.user_id=?", Integer.class, uid);
        Integer qualifiedViews = db.queryForObject("SELECT COUNT(*) FROM post_watch_sessions w JOIN posts p ON p.id=w.post_id WHERE p.user_id=? AND w.qualified=TRUE", Integer.class, uid);
        Long watchSeconds = db.queryForObject("SELECT COALESCE(SUM(w.watched_seconds),0) FROM post_watch_sessions w JOIN posts p ON p.id=w.post_id WHERE p.user_id=?", Long.class, uid);
        Long paidMinor = db.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM creator_earnings_ledger WHERE creator_id=? AND status='paid'", Long.class, uid);
        Long pendingMinor = db.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM creator_earnings_ledger WHERE creator_id=? AND status IN ('pending','approved')", Long.class, uid);

        return Map.of(
            "creatorMode", Boolean.TRUE.equals(profile.get("creatorMode")),
            "monetizationStatus", String.valueOf(profile.get("monetizationStatus")),
            "metrics", Map.of(
                "posts", posts == null ? 0 : posts,
                "followers", followers == null ? 0 : followers,
                "following", following == null ? 0 : following,
                "likesReceived", likes == null ? 0 : likes,
                "commentsReceived", comments == null ? 0 : comments,
                "uniqueViews", views == null ? 0 : views,
                "qualifiedWatchSessions", qualifiedViews == null ? 0 : qualifiedViews,
                "watchTimeSeconds", watchSeconds == null ? 0L : watchSeconds
            ),
            "earnings", Map.of(
                "currency", "INR",
                "paidMinorUnits", paidMinor == null ? 0L : paidMinor,
                "pendingMinorUnits", pendingMinor == null ? 0L : pendingMinor,
                "live", false
            ),
            "contentViewsAvailable", true,
            "qualifiedViewsAvailable", true,
            "message", "Server-timed watch sessions are tracked for development metrics only. They are not revenue-eligible; monetization has not launched."
        );
    }

    @GetMapping("/eligibility")
    public Map<String,Object> eligibility(HttpServletRequest request) {
        long uid = userId(request);
        ensureCreatorProfile(uid);
        return Map.of(
            "status", "not_launched",
            "eligible", false,
            "requirements", new String[] {
                "Original content and rights to all uploaded media",
                "Community standards and advertiser-suitability compliance",
                "Verified identity and payout details before cash payouts",
                "Supported country and age requirements",
                "Server-validated qualified views and fraud checks"
            },
            "message", "Eligibility rules and creator payouts will be activated only after RAVIKO monetization launches."
        );
    }
}
