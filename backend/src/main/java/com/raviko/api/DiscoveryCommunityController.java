package com.raviko.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class DiscoveryCommunityController {
    private final JdbcTemplate db;
    private final String translationKey;

    public DiscoveryCommunityController(JdbcTemplate db,
            @Value("${raviko.translation-api-key:}") String translationKey) {
        this.db = db;
        this.translationKey = translationKey == null ? "" : translationKey.trim();
    }

    private long me(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var ids = db.query("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?",
                (rs,n) -> rs.getLong(1), AuthController.hash(h.substring(7).trim()), LocalDateTime.now());
        if (ids.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return ids.get(0);
    }

    public record Interests(@Size(max=20) List<@NotBlank @Size(max=60) String> interests) {}
    @GetMapping("/discovery/interests")
    public Map<String,Object> interests(HttpServletRequest req) {
        long uid=me(req);
        return Map.of("items", db.queryForList("SELECT interest FROM user_interests WHERE user_id=? ORDER BY interest", uid));
    }

    @PutMapping("/discovery/interests")
    public Map<String,Object> saveInterests(@Valid @RequestBody Interests body,HttpServletRequest req) {
        long uid=me(req);
        List<String> values=body.interests()==null?List.of():body.interests().stream()
                .map(s->s.trim().toLowerCase(java.util.Locale.ROOT)).filter(s->!s.isEmpty()).distinct().toList();
        if(values.size()>20) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose up to 20 interests");
        db.update("DELETE FROM user_interests WHERE user_id=?",uid);
        for(String value:values) db.update("INSERT INTO user_interests(user_id,interest) VALUES(?,?)",uid,value);
        return Map.of("saved",values.size(),"items",values);
    }

    // Ranking uses explicit interests, followed creators, and recent community engagement.
    // It is a transparent first-stage recommender, not a trained/AI model.
    @GetMapping("/discovery/feed")
    public Map<String,Object> recommendedFeed(@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size,HttpServletRequest req) {
        long uid=me(req);
        int p=Math.max(0,Math.min(page,1000)), n=Math.max(1,Math.min(size,40));
        String sql="SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt,"+
          "(SELECT COUNT(*) FROM post_reactions r WHERE r.post_id=p.id AND r.reaction='like') AS likeCount,"+
          "(SELECT COUNT(*) FROM comments c WHERE c.post_id=p.id) AS commentCount,"+
          "(SELECT COUNT(*) FROM post_daily_views v WHERE v.post_id=p.id) AS viewsCount,"+
          "(CASE WHEN EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=p.user_id) THEN 5 ELSE 0 END + "+
          "(SELECT COUNT(*)*3 FROM post_topics t JOIN user_interests i ON LOWER(i.interest)=LOWER(t.topic) WHERE t.post_id=p.id AND i.user_id=?) + "+
          "(SELECT COUNT(*) FROM post_reactions r WHERE r.post_id=p.id AND r.user_id=?)) AS recommendationScore "+
          "FROM posts p JOIN users u ON u.id=p.user_id LEFT JOIN profile_settings ps ON ps.user_id=p.user_id "+
          "WHERE (p.user_id=? OR COALESCE(ps.visibility,'public')='public' OR "+
          "(COALESCE(ps.visibility,'public')='followers' AND EXISTS(SELECT 1 FROM follows f WHERE f.follower_id=? AND f.followed_id=p.user_id))) "+
          "AND NOT EXISTS(SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=p.user_id) OR (b.blocker_id=p.user_id AND b.blocked_id=?)) "+
          "ORDER BY recommendationScore DESC,p.created_at DESC,p.id DESC LIMIT ? OFFSET ?";
        return Map.of("items",db.queryForList(sql,uid,uid,uid,uid,uid,uid,uid,n,p*n));
    }

    public record CommunityRequest(@NotBlank @Size(max=100) String name,
            @Size(max=500) String description,@NotBlank @Size(max=60) String topic,
            @Size(max=100) String city,@Size(max=16) String visibility) {}
    @PostMapping("/communities")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> createCommunity(@Valid @RequestBody CommunityRequest body,HttpServletRequest req) {
        long uid=me(req);
        String name=body.name().trim(), topic=body.topic().trim().toLowerCase(java.util.Locale.ROOT);
        String visibility=body.visibility()==null?"public":body.visibility().trim().toLowerCase(java.util.Locale.ROOT);
        if(!List.of("public","private").contains(visibility)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid visibility");
        db.update("INSERT INTO communities(name,description,topic,city,created_by,visibility) VALUES(?,?,?,?,?,?)",
                name,body.description()==null?"":body.description().trim(),topic,
                body.city()==null?"":body.city().trim(),uid,visibility);
        Long id=db.queryForObject("SELECT MAX(id) FROM communities WHERE created_by=?",Long.class,uid);
        db.update("INSERT INTO community_members(community_id,user_id,role) VALUES(?,?,'owner')",id,uid);
        return Map.of("id",id,"name",name,"topic",topic,"visibility",visibility);
    }

    @GetMapping("/communities")
    public Map<String,Object> communities(@RequestParam(required=false) String topic,
            @RequestParam(required=false) String city,HttpServletRequest req) {
        long uid=me(req);
        String t=topic==null?"":topic.trim().toLowerCase(java.util.Locale.ROOT);
        String c=city==null?"":city.trim();
        return Map.of("items",db.queryForList("SELECT c.id,c.name,c.description,c.topic,c.city,c.visibility,c.created_at AS createdAt,"+
          "(SELECT COUNT(*) FROM community_members m WHERE m.community_id=c.id) AS memberCount,"+
          "EXISTS(SELECT 1 FROM community_members mine WHERE mine.community_id=c.id AND mine.user_id=?) AS joined "+
          "FROM communities c WHERE (c.visibility='public' OR EXISTS(SELECT 1 FROM community_members m WHERE m.community_id=c.id AND m.user_id=?)) "+
          "AND (?='' OR LOWER(c.topic)=?) AND (?='' OR LOWER(c.city)=LOWER(?)) ORDER BY memberCount DESC,c.created_at DESC",
          uid,uid,t,t,c,c));
    }

    @PostMapping("/communities/{id}/join")
    public Map<String,Object> joinCommunity(@PathVariable long id,HttpServletRequest req) {
        long uid=me(req);
        var rows=db.query("SELECT visibility FROM communities WHERE id=?",(rs,n)->rs.getString(1),id);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Community not found");
        if("private".equals(rows.get(0))) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Private community requires an invitation");
        Integer exists=db.queryForObject("SELECT COUNT(*) FROM community_members WHERE community_id=? AND user_id=?",Integer.class,id,uid);
        if(exists==null||exists==0) db.update("INSERT INTO community_members(community_id,user_id) VALUES(?,?)",id,uid);
        return Map.of("joined",true,"communityId",id);
    }

    @DeleteMapping("/communities/{id}/leave")
    public Map<String,Object> leaveCommunity(@PathVariable long id,HttpServletRequest req) {
        long uid=me(req);
        var rows=db.query("SELECT role FROM community_members WHERE community_id=? AND user_id=?",
                (rs,n)->rs.getString(1),id,uid);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Community membership not found");
        if("owner".equals(rows.get(0))) {
            Integer members=db.queryForObject("SELECT COUNT(*) FROM community_members WHERE community_id=?",Integer.class,id);
            if(members!=null && members>1)
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Community owner cannot leave while other members remain");
            db.update("DELETE FROM community_posts WHERE community_id=?",id);
            db.update("DELETE FROM community_members WHERE community_id=?",id);
            db.update("DELETE FROM communities WHERE id=?",id);
            return Map.of("left",true,"deleted",true);
        }
        db.update("DELETE FROM community_members WHERE community_id=? AND user_id=?",id,uid);
        return Map.of("left",true,"deleted",false);
    }

    @GetMapping("/communities/{id}/posts")
    public Map<String,Object> communityPosts(@PathVariable long id,HttpServletRequest req) {
        long uid=me(req);
        Integer member=db.queryForObject("SELECT COUNT(*) FROM community_members WHERE community_id=? AND user_id=?",Integer.class,id,uid);
        String visibility=db.query("SELECT visibility FROM communities WHERE id=?",(rs,n)->rs.getString(1),id)
                .stream().findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        if("private".equals(visibility)&&(member==null||member==0)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return Map.of("items",db.queryForList("SELECT p.id,p.user_id AS userId,u.name,p.body,p.created_at AS createdAt FROM community_posts p JOIN users u ON u.id=p.user_id WHERE p.community_id=? ORDER BY p.created_at DESC LIMIT 100",id));
    }

    public record CommunityPost(@NotBlank @Size(max=2000) String body) {}
    @PostMapping("/communities/{id}/posts")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> addCommunityPost(@PathVariable long id,@Valid @RequestBody CommunityPost body,HttpServletRequest req) {
        long uid=me(req);
        Integer member=db.queryForObject("SELECT COUNT(*) FROM community_members WHERE community_id=? AND user_id=?",Integer.class,id,uid);
        if(member==null||member==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Join the community first");
        db.update("INSERT INTO community_posts(community_id,user_id,body) VALUES(?,?,?)",id,uid,body.body().trim());
        Long postId=db.queryForObject("SELECT MAX(id) FROM community_posts WHERE community_id=? AND user_id=?",Long.class,id,uid);
        return Map.of("id",postId,"communityId",id,"body",body.body().trim());
    }

    @GetMapping("/creator/badges")
    public Map<String,Object> badges(HttpServletRequest req) {
        long uid=me(req);
        Integer followers=db.queryForObject("SELECT COUNT(*) FROM follows WHERE followed_id=?",Integer.class,uid);
        Integer likes=db.queryForObject("SELECT COUNT(*) FROM post_reactions r JOIN posts p ON p.id=r.post_id WHERE p.user_id=? AND r.reaction='like'",Integer.class,uid);
        int f=followers==null?0:followers, l=likes==null?0:likes;
        if(f>=10) award(uid,"rising_creator");
        if(f>=100) award(uid,"community_favorite");
        if(l>=500) award(uid,"engagement_star");
        return Map.of("items",db.queryForList("SELECT badge_code AS code,awarded_at AS awardedAt FROM creator_badges WHERE user_id=? ORDER BY awarded_at",uid),
                "metrics",Map.of("followers",f,"likesReceived",l),"cashRewardEnabled",false);
    }
    private void award(long uid,String code) {
        Integer n=db.queryForObject("SELECT COUNT(*) FROM creator_badges WHERE user_id=? AND badge_code=?",Integer.class,uid,code);
        if(n==null||n==0) db.update("INSERT INTO creator_badges(user_id,badge_code) VALUES(?,?)",uid,code);
    }

    @GetMapping("/translation/status")
    public Map<String,Object> translationStatus(HttpServletRequest req) {
        me(req);
        return Map.of("provider","Google Cloud Translation","configured",!translationKey.isBlank(),
                "videoSubtitlePipelineReady",false,
                "message",translationKey.isBlank()?"Translation API key is not configured.":"Text translation is configured; video transcription/subtitle workflow is not yet configured.");
    }

    public record TranslateRequest(@NotBlank @Size(max=4000) String text,
            @NotBlank @Size(max=12) String targetLanguage) {}
    @PostMapping("/translation/text")
    public Map<String,Object> translateText(@Valid @RequestBody TranslateRequest body,HttpServletRequest req) {
        me(req);
        if(translationKey.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Translation provider is not configured");
        try {
            Map<?,?> response=RestClient.create().post()
                    .uri("https://translation.googleapis.com/language/translate/v2?key="+translationKey)
                    .body(Map.of("q",body.text(),"target",body.targetLanguage(),"format","text"))
                    .retrieve().body(Map.class);
            if(response==null) throw new IllegalStateException("Empty translation response");
            Map<?,?> data=(Map<?,?>)response.get("data");
            List<?> translations=(List<?>)data.get("translations");
            Map<?,?> first=(Map<?,?>)translations.get(0);
            return Map.of("translatedText",String.valueOf(first.get("translatedText")),
                    "targetLanguage",body.targetLanguage(),"provider","Google Cloud Translation");
        } catch(Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"Translation provider request failed");
        }
    }
}
