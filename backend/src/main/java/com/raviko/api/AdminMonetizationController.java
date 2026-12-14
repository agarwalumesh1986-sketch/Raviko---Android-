package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/monetization")
public class AdminMonetizationController {
    private final JdbcTemplate db;
    private final String adminEmail;
    public AdminMonetizationController(JdbcTemplate db, @Value("${raviko.admin-email:}") String adminEmail) {
        this.db = db; this.adminEmail = adminEmail == null ? "" : adminEmail.trim().toLowerCase();
    }
    private long requireAdmin(HttpServletRequest request) {
        if (adminEmail.isBlank()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access is not configured");
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var ids = db.query("SELECT id FROM users WHERE email=? AND id=(SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?)",
            (rs,n)->rs.getLong(1), adminEmail, AuthController.hash(header.substring(7).trim()), LocalDateTime.now());
        if (ids.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required");
        return ids.get(0);
    }
    public record StatusRequest(@NotBlank String status) {}
    public record EarningRequest(@Min(1) long creatorId, @Min(1) long amountMinor,
        @NotBlank String sourceType, @Size(max=100) String reference) {}
    public record PayoutRequest(@NotBlank @Size(max=100) String payoutReference) {}
    public record CampaignRequest(@NotBlank @Size(max=120) String name, @NotBlank @Size(max=190) String advertiser,
        @NotBlank String placement, @Min(1) long budgetMinor) {}

    @GetMapping("/overview")
    public Map<String,Object> overview(HttpServletRequest request) {
        requireAdmin(request);
        Integer creators=db.queryForObject("SELECT COUNT(*) FROM creator_profiles",Integer.class);
        Integer eligible=db.queryForObject("SELECT COUNT(*) FROM creator_profiles WHERE monetization_status='eligible'",Integer.class);
        Long pending=db.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM creator_earnings_ledger WHERE status IN ('pending','approved')",Long.class);
        Long paid=db.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM creator_earnings_ledger WHERE status='paid'",Long.class);
        Integer campaigns=db.queryForObject("SELECT COUNT(*) FROM ad_campaigns",Integer.class);
        Long adBudget=db.queryForObject("SELECT COALESCE(SUM(budget_minor),0) FROM ad_campaigns",Long.class);
        return Map.of("creators",creators==null?0:creators,"eligibleCreators",eligible==null?0:eligible,
            "pendingCreatorPayoutMinor",pending==null?0L:pending,"paidCreatorPayoutMinor",paid==null?0L:paid,
            "campaigns",campaigns==null?0:campaigns,"campaignBudgetMinor",adBudget==null?0L:adBudget,
            "currency","INR","note","Campaign budgets are not recognized revenue; only reconciled ad-network receipts count as revenue.");
    }
    @GetMapping("/creators")
    public java.util.List<Map<String,Object>> creators(HttpServletRequest request) {
        requireAdmin(request);
        return db.queryForList("SELECT u.id AS creatorId,u.name,u.email,cp.creator_mode AS creatorMode,cp.monetization_status AS monetizationStatus,COALESCE((SELECT SUM(amount_minor) FROM creator_earnings_ledger l WHERE l.creator_id=u.id AND l.status IN ('pending','approved')),0) AS pendingMinor,COALESCE((SELECT SUM(amount_minor) FROM creator_earnings_ledger l WHERE l.creator_id=u.id AND l.status='paid'),0) AS paidMinor FROM creator_profiles cp JOIN users u ON u.id=cp.user_id ORDER BY cp.updated_at DESC");
    }
    @PatchMapping("/creators/{creatorId}/status")
    public Map<String,Object> setStatus(@PathVariable long creatorId,@Valid @RequestBody StatusRequest body,HttpServletRequest request) {
        requireAdmin(request);
        String status=body.status().trim().toLowerCase();
        if(!java.util.Set.of("under_review","eligible","restricted","not_eligible").contains(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid monetization status");
        int changed=db.update("UPDATE creator_profiles SET monetization_status=?,updated_at=? WHERE user_id=?",status,LocalDateTime.now(),creatorId);
        if(changed==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Creator profile not found");
        return Map.of("creatorId",creatorId,"monetizationStatus",status);
    }
    @PostMapping("/earnings")
    public Map<String,Object> addEarning(@Valid @RequestBody EarningRequest body,HttpServletRequest request) {
        requireAdmin(request);
        String source=body.sourceType().trim().toLowerCase();
        if(!java.util.Set.of("content","gift","subscription","brand_deal","adjustment").contains(source))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid earning source");
        Integer eligible=db.queryForObject("SELECT COUNT(*) FROM creator_profiles WHERE user_id=? AND monetization_status='eligible'",Integer.class,body.creatorId());
        if(eligible==null||eligible==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Creator is not approved for monetization");
        db.update("INSERT INTO creator_earnings_ledger(creator_id,source_type,source_reference,amount_minor,status) VALUES(?,?,?,?, 'approved')",
            body.creatorId(),source,body.reference()==null?"":body.reference().trim(),body.amountMinor());
        return Map.of("status","approved","creatorId",body.creatorId(),"amountMinor",body.amountMinor(),"currency","INR");
    }
    @GetMapping("/payouts")
    public java.util.List<Map<String,Object>> payouts(HttpServletRequest request) {
        requireAdmin(request);
        return db.queryForList("SELECT l.id AS ledgerId,l.creator_id AS creatorId,u.name AS creatorName,l.source_type AS sourceType,l.source_reference AS sourceReference,l.amount_minor AS amountMinor,l.status,l.created_at AS createdAt FROM creator_earnings_ledger l JOIN users u ON u.id=l.creator_id WHERE l.status='approved' ORDER BY l.created_at ASC");
    }
    @PostMapping("/payouts/{ledgerId}/mark-paid")
    public Map<String,Object> markPaid(@PathVariable long ledgerId,@Valid @RequestBody PayoutRequest body,HttpServletRequest request) {
        requireAdmin(request);
        int changed=db.update("UPDATE creator_earnings_ledger SET status='paid',source_reference=? WHERE id=? AND status='approved'",
            "payout:"+body.payoutReference().trim(),ledgerId);
        if(changed==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Only approved, unpaid ledger entries can be marked paid");
        return Map.of("ledgerId",ledgerId,"status","paid","payoutReference",body.payoutReference().trim());
    }
    @PostMapping("/campaigns")
    public Map<String,Object> createCampaign(@Valid @RequestBody CampaignRequest body,HttpServletRequest request) {
        requireAdmin(request);
        String placement=body.placement().trim().toLowerCase();
        if(!java.util.Set.of("feed","video","reels","story").contains(placement))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid ad placement");
        db.update("INSERT INTO ad_campaigns(name,advertiser,placement,budget_minor,status) VALUES(?,?,?,?,'draft')",
            body.name().trim(),body.advertiser().trim(),placement,body.budgetMinor());
        Long id=db.queryForObject("SELECT MAX(id) FROM ad_campaigns",Long.class);
        return Map.of("campaignId",id,"status","draft","message","Campaign saved as draft; no ads are served and no revenue is recorded until ad-network integration and approval.");
    }
    @GetMapping("/campaigns")
    public java.util.List<Map<String,Object>> campaigns(HttpServletRequest request) {
        requireAdmin(request);
        return db.queryForList("SELECT id,name,advertiser,placement,budget_minor AS budgetMinor,status,created_at AS createdAt FROM ad_campaigns ORDER BY id DESC");
    }
}
