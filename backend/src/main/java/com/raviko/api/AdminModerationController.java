package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminModerationController {
    private final JdbcTemplate db;
    private final String adminEmail;

    public AdminModerationController(JdbcTemplate db,
            @Value("${raviko.admin-email:}") String adminEmail) {
        this.db = db;
        this.adminEmail = adminEmail == null ? "" : adminEmail.trim().toLowerCase();
    }

    private void requireAdmin(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer "))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var emails = db.query("SELECT u.email FROM sessions s JOIN users u ON u.id=s.user_id WHERE s.token_hash=? AND s.expires_at>?",
                (rs, n) -> rs.getString(1), AuthController.hash(header.substring(7).trim()), LocalDateTime.now());
        if (emails.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (adminEmail.isBlank() || !adminEmail.equals(emails.get(0).toLowerCase()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access is not configured for this account");
    }

    @GetMapping("/reports")
    public List<Map<String,Object>> reports(@RequestParam(defaultValue="pending") String status,
                                            HttpServletRequest request) {
        requireAdmin(request);
        if (!List.of("pending", "resolved", "dismissed").contains(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid report status");
        return db.queryForList("SELECT r.id,r.post_id AS postId,r.reason,r.status,r.created_at AS createdAt," +
                "p.user_id AS postOwnerId,owner.name AS postOwnerName,reporter.id AS reporterId,reporter.name AS reporterName,p.body AS postBody " +
                "FROM post_reports r JOIN posts p ON p.id=r.post_id JOIN users owner ON owner.id=p.user_id " +
                "JOIN users reporter ON reporter.id=r.reporter_id WHERE r.status=? ORDER BY r.created_at ASC,r.id ASC", status);
    }

    public record ReviewReport(@NotBlank String status) {}

    @PatchMapping("/reports/{reportId}")
    public Map<String,Object> review(@PathVariable long reportId, @Valid @RequestBody ReviewReport body,
                                     HttpServletRequest request) {
        requireAdmin(request);
        String status = body.status().trim().toLowerCase();
        if (!List.of("resolved", "dismissed").contains(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Status must be resolved or dismissed");
        int changed = db.update("UPDATE post_reports SET status=? WHERE id=? AND status='pending'", status, reportId);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pending report not found");
        return Map.of("reportId", reportId, "status", status);
    }
}
