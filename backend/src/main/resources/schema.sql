CREATE TABLE IF NOT EXISTS users (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 name VARCHAR(80) NOT NULL,
 email VARCHAR(190) NOT NULL UNIQUE,
 password_hash VARCHAR(100) NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS user_contact_details (
 user_id BIGINT PRIMARY KEY,
 first_name VARCHAR(60) NOT NULL,
 last_name VARCHAR(60) NOT NULL,
 mobile VARCHAR(10) NOT NULL UNIQUE,
 address VARCHAR(500) NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_contact_user FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS sessions (
 token_hash CHAR(64) PRIMARY KEY,
 user_id BIGINT NOT NULL,
 expires_at TIMESTAMP NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_session_user FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS posts (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 user_id BIGINT NOT NULL,
 body VARCHAR(5000) NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_post_user FOREIGN KEY (user_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_posts_created ON posts(created_at);
CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);

CREATE TABLE IF NOT EXISTS post_reactions (
 post_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 reaction VARCHAR(20) NOT NULL DEFAULT 'like',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(post_id,user_id),
 CONSTRAINT fk_reaction_post FOREIGN KEY(post_id) REFERENCES posts(id),
 CONSTRAINT fk_reaction_user FOREIGN KEY(user_id) REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS post_reports (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 post_id BIGINT NOT NULL,
 reporter_id BIGINT NOT NULL,
 reason VARCHAR(500) NOT NULL,
 status VARCHAR(20) NOT NULL DEFAULT 'pending',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_report_post FOREIGN KEY(post_id) REFERENCES posts(id),
 CONSTRAINT fk_report_user FOREIGN KEY(reporter_id) REFERENCES users(id),
 CONSTRAINT uq_post_report UNIQUE(post_id,reporter_id)
);
CREATE INDEX IF NOT EXISTS idx_post_reports_status ON post_reports(status,created_at);

CREATE TABLE IF NOT EXISTS comments (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 post_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 body VARCHAR(2000) NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_comment_post FOREIGN KEY(post_id) REFERENCES posts(id),
 CONSTRAINT fk_comment_user FOREIGN KEY(user_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_comments_post ON comments(post_id,created_at);

CREATE TABLE IF NOT EXISTS follows (
 follower_id BIGINT NOT NULL,
 followed_id BIGINT NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(follower_id,followed_id),
 CONSTRAINT fk_follow_follower FOREIGN KEY(follower_id) REFERENCES users(id),
 CONSTRAINT fk_follow_followed FOREIGN KEY(followed_id) REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS friend_requests (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 sender_id BIGINT NOT NULL,
 receiver_id BIGINT NOT NULL,
 status VARCHAR(20) NOT NULL DEFAULT 'pending',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_friend_sender FOREIGN KEY(sender_id) REFERENCES users(id),
 CONSTRAINT fk_friend_receiver FOREIGN KEY(receiver_id) REFERENCES users(id),
 CONSTRAINT chk_friend_status CHECK (status IN ('pending','accepted','declined','cancelled'))
);
CREATE TABLE IF NOT EXISTS blocks (
 blocker_id BIGINT NOT NULL,
 blocked_id BIGINT NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(blocker_id,blocked_id),
 CONSTRAINT fk_block_blocker FOREIGN KEY(blocker_id) REFERENCES users(id),
 CONSTRAINT fk_block_blocked FOREIGN KEY(blocked_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_friend_receiver_status ON friend_requests(receiver_id,status,created_at);

CREATE TABLE IF NOT EXISTS conversations (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 type VARCHAR(12) NOT NULL DEFAULT 'direct',
 title VARCHAR(120),
 created_by BIGINT NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_conversation_creator FOREIGN KEY(created_by) REFERENCES users(id),
 CONSTRAINT chk_conversation_type CHECK (type IN ('direct','group'))
);
CREATE TABLE IF NOT EXISTS conversation_members (
 conversation_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 joined_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(conversation_id,user_id),
 CONSTRAINT fk_member_conversation FOREIGN KEY(conversation_id) REFERENCES conversations(id),
 CONSTRAINT fk_member_user FOREIGN KEY(user_id) REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS messages (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 conversation_id BIGINT NOT NULL,
 sender_id BIGINT NOT NULL,
 body VARCHAR(5000) NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_message_conversation FOREIGN KEY(conversation_id) REFERENCES conversations(id),
 CONSTRAINT fk_message_sender FOREIGN KEY(sender_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_messages_conversation ON messages(conversation_id,id);
CREATE INDEX IF NOT EXISTS idx_conversation_members_user ON conversation_members(user_id,conversation_id);

CREATE TABLE IF NOT EXISTS user_profiles (
 user_id BIGINT PRIMARY KEY,
 bio VARCHAR(500) NOT NULL DEFAULT '',
 avatar_url VARCHAR(1000),
 cover_url VARCHAR(1000),
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_profile_user FOREIGN KEY(user_id) REFERENCES users(id)
);

CREATE TABLE IF NOT EXISTS profile_settings (
 user_id BIGINT PRIMARY KEY,
 visibility VARCHAR(20) NOT NULL DEFAULT 'public',
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_profile_settings_user FOREIGN KEY(user_id) REFERENCES users(id),
 CONSTRAINT chk_profile_visibility CHECK (visibility IN ('public','followers','private'))
);
CREATE TABLE IF NOT EXISTS notifications (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 user_id BIGINT NOT NULL,
 actor_id BIGINT,
 type VARCHAR(30) NOT NULL,
 reference_id BIGINT,
 message VARCHAR(250) NOT NULL,
 is_read BOOLEAN NOT NULL DEFAULT FALSE,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_notification_user FOREIGN KEY(user_id) REFERENCES users(id),
 CONSTRAINT fk_notification_actor FOREIGN KEY(actor_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_notifications_user ON notifications(user_id,is_read,created_at);

CREATE TABLE IF NOT EXISTS media_assets (
 id VARCHAR(36) PRIMARY KEY,
 user_id BIGINT NOT NULL,
 original_name VARCHAR(255) NOT NULL,
 content_type VARCHAR(100) NOT NULL,
 storage_name VARCHAR(80) NOT NULL UNIQUE,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_media_user FOREIGN KEY(user_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_media_user ON media_assets(user_id,created_at);

CREATE TABLE IF NOT EXISTS post_media (
 post_id BIGINT NOT NULL,
 media_id VARCHAR(36) NOT NULL UNIQUE,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(post_id,media_id),
 CONSTRAINT fk_post_media_post FOREIGN KEY(post_id) REFERENCES posts(id),
 CONSTRAINT fk_post_media_asset FOREIGN KEY(media_id) REFERENCES media_assets(id)
);
CREATE INDEX IF NOT EXISTS idx_post_media_post ON post_media(post_id);

CREATE TABLE IF NOT EXISTS creator_profiles (
 user_id BIGINT PRIMARY KEY,
 creator_mode BOOLEAN NOT NULL DEFAULT FALSE,
 monetization_status VARCHAR(24) NOT NULL DEFAULT 'not_launched',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_creator_profile_user FOREIGN KEY(user_id) REFERENCES users(id),
 CONSTRAINT chk_creator_monetization_status CHECK (monetization_status IN ('not_launched','under_review','eligible','restricted','not_eligible'))
);
CREATE TABLE IF NOT EXISTS creator_earnings_ledger (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 creator_id BIGINT NOT NULL,
 source_type VARCHAR(24) NOT NULL,
 source_reference VARCHAR(100),
 amount_minor BIGINT NOT NULL,
 currency CHAR(3) NOT NULL DEFAULT 'INR',
 status VARCHAR(20) NOT NULL DEFAULT 'pending',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_creator_ledger_user FOREIGN KEY(creator_id) REFERENCES users(id),
 CONSTRAINT chk_creator_ledger_source CHECK (source_type IN ('content','gift','subscription','brand_deal','adjustment')),
 CONSTRAINT chk_creator_ledger_status CHECK (status IN ('pending','approved','paid','reversed'))
);
CREATE INDEX IF NOT EXISTS idx_creator_ledger_user ON creator_earnings_ledger(creator_id,created_at);

CREATE TABLE IF NOT EXISTS post_daily_views (
 post_id BIGINT NOT NULL,
 viewer_id BIGINT NOT NULL,
 view_date DATE NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(post_id,viewer_id,view_date),
 CONSTRAINT fk_daily_view_post FOREIGN KEY(post_id) REFERENCES posts(id),
 CONSTRAINT fk_daily_view_user FOREIGN KEY(viewer_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_post_daily_views_post_date ON post_daily_views(post_id,view_date);

CREATE TABLE IF NOT EXISTS post_watch_sessions (
 session_id VARCHAR(36) PRIMARY KEY,
 post_id BIGINT NOT NULL,
 viewer_id BIGINT NOT NULL,
 last_heartbeat_at TIMESTAMP NOT NULL,
 watched_seconds BIGINT NOT NULL DEFAULT 0,
 qualified BOOLEAN NOT NULL DEFAULT FALSE,
 active BOOLEAN NOT NULL DEFAULT TRUE,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_watch_post FOREIGN KEY(post_id) REFERENCES posts(id),
 CONSTRAINT fk_watch_user FOREIGN KEY(viewer_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_watch_creator ON post_watch_sessions(post_id,qualified);

CREATE TABLE IF NOT EXISTS post_daily_qualified_views (
 post_id BIGINT NOT NULL,
 viewer_id BIGINT NOT NULL,
 view_date DATE NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(post_id,viewer_id,view_date),
 CONSTRAINT fk_qualified_view_post FOREIGN KEY(post_id) REFERENCES posts(id),
 CONSTRAINT fk_qualified_view_user FOREIGN KEY(viewer_id) REFERENCES users(id)
);
CREATE INDEX IF NOT EXISTS idx_qualified_views_post_date ON post_daily_qualified_views(post_id,view_date);


CREATE TABLE IF NOT EXISTS dismissed_suggestions (
 user_id BIGINT NOT NULL,
 dismissed_user_id BIGINT NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(user_id,dismissed_user_id),
 CONSTRAINT fk_dismissed_user FOREIGN KEY(user_id) REFERENCES users(id),
 CONSTRAINT fk_dismissed_target FOREIGN KEY(dismissed_user_id) REFERENCES users(id)
);

-- RAVIKO social features: expiring stories, marketplace listings and events
CREATE TABLE IF NOT EXISTS stories (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 user_id BIGINT NOT NULL,
 media_id VARCHAR(36) NOT NULL,
 caption VARCHAR(500) NOT NULL DEFAULT '',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 expires_at TIMESTAMP NOT NULL,
 CONSTRAINT fk_story_user FOREIGN KEY(user_id) REFERENCES users(id),
 CONSTRAINT fk_story_media FOREIGN KEY(media_id) REFERENCES media_assets(id)
);
CREATE INDEX IF NOT EXISTS idx_stories_expiry ON stories(expires_at,user_id);
CREATE TABLE IF NOT EXISTS marketplace_listings (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 seller_id BIGINT NOT NULL,
 title VARCHAR(120) NOT NULL,
 description VARCHAR(2000) NOT NULL DEFAULT '',
 price_minor BIGINT NOT NULL,
 currency CHAR(3) NOT NULL DEFAULT 'INR',
 category VARCHAR(60) NOT NULL,
 city VARCHAR(80) NOT NULL,
 media_id VARCHAR(36),
 status VARCHAR(16) NOT NULL DEFAULT 'active',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_listing_seller FOREIGN KEY(seller_id) REFERENCES users(id),
 CONSTRAINT fk_listing_media FOREIGN KEY(media_id) REFERENCES media_assets(id),
 CONSTRAINT chk_listing_price CHECK(price_minor>=0),
 CONSTRAINT chk_listing_status CHECK(status IN ('active','sold','removed'))
);
CREATE INDEX IF NOT EXISTS idx_marketplace_browse ON marketplace_listings(status,category,city,created_at);
CREATE TABLE IF NOT EXISTS events (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 host_id BIGINT NOT NULL,
 title VARCHAR(120) NOT NULL,
 description VARCHAR(2000) NOT NULL DEFAULT '',
 location VARCHAR(200) NOT NULL,
 starts_at TIMESTAMP NOT NULL,
 ends_at TIMESTAMP,
 visibility VARCHAR(16) NOT NULL DEFAULT 'public',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_event_host FOREIGN KEY(host_id) REFERENCES users(id),
 CONSTRAINT chk_event_visibility CHECK(visibility IN ('public','followers','private'))
);
CREATE INDEX IF NOT EXISTS idx_events_start ON events(starts_at,visibility);
CREATE TABLE IF NOT EXISTS event_responses (
 event_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 response VARCHAR(12) NOT NULL,
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(event_id,user_id),
 CONSTRAINT fk_event_response_event FOREIGN KEY(event_id) REFERENCES events(id),
 CONSTRAINT fk_event_response_user FOREIGN KEY(user_id) REFERENCES users(id),
 CONSTRAINT chk_event_response CHECK(response IN ('interested','going','not_going'))
);


CREATE TABLE IF NOT EXISTS ad_campaigns (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 name VARCHAR(120) NOT NULL,
 advertiser VARCHAR(190) NOT NULL,
 placement VARCHAR(20) NOT NULL,
 budget_minor BIGINT NOT NULL,
 status VARCHAR(20) NOT NULL DEFAULT 'draft',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT chk_ad_campaign_placement CHECK (placement IN ('feed','video','reels','story')),
 CONSTRAINT chk_ad_campaign_budget CHECK (budget_minor>0),
 CONSTRAINT chk_ad_campaign_status CHECK (status IN ('draft','pending_review','active','paused','completed','rejected'))
);
CREATE INDEX IF NOT EXISTS idx_ad_campaign_status ON ad_campaigns(status,created_at);
