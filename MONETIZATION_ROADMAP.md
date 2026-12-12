# RAVIKO monetization plan

This is a product roadmap, not a statement that payments or advertising are already live. Do not show earnings or payouts until a real provider integration and server-side verification are in place.

## Facebook-style creator monetization model for RAVIKO

Build one unified **RAVIKO Creator Monetization** program rather than separate unrelated video bonus schemes. The Facebook reference model now includes performance-based monetization across eligible Reels, longer videos, Stories, photos and text posts, with creator support and brand partnerships alongside it. Meta's published program information also describes qualified views, earnings-rate estimates and non-qualified-view explanations.

### 1. Unified content monetization
- Eligible public Reels/short videos, longer videos, Stories, photos and text posts can earn from a creator pool funded by monetization revenue.
- Earnings are performance-based, not a guaranteed fixed amount per view.
- Creator dashboard metrics: qualified views, non-qualified views with reasons, watch time, engagement, estimated earnings, earnings rate per 1,000 qualified views, finalized earnings and payout history.
- Apply originality, copyright, community standards, advertiser suitability, invalid-traffic and anti-spam checks.
- Only show “eligible”, “at risk”, “restricted” or “not eligible” statuses based on actual server-side checks.

### 2. RAVIKO Stars / fan gifts
- Fans buy virtual gifts and send them on eligible creator posts or live streams.
- Creators see received gifts, pending balance and finalized balance.
- Server-side ledger, refunds, chargebacks, abuse prevention and clear creator/platform share are mandatory.
- Use RAVIKO branding; do not copy Meta/Facebook trademarks or UI assets.

### 3. Creator subscriptions
- Monthly support subscriptions with exclusive posts/videos, subscriber badges and private groups.
- Show price, renewal date, cancellation and benefits clearly.
- Android digital purchases require Google Play Billing where applicable, with server-side purchase-token verification and subscription lifecycle handling.

### 4. Brand partnerships
- Creator discovery profile and collaboration requests.
- Paid partnership disclosure on posts, campaign terms, deliverables and advertiser/creator insights.
- Sponsored content must be clearly labelled and reviewed.

### 5. Creator Professional Dashboard
- Monetization overview and eligibility checker.
- Content performance, qualified views, watch time, earnings estimate, non-qualified reasons.
- Payout setup, tax/KYC status, payout history and policy violations/appeals.
- Admin moderation, audit trail and fraud review tools.

### 6. RAVIKO eligibility policy
- Require adult age for cash monetization, verified identity/payout details, supported payout country, original content and policy compliance.
- Set RAVIKO-specific follower, activity and view thresholds only after product launch data and legal review. Do not copy Facebook's thresholds or imply Facebook eligibility transfers to RAVIKO.
- Use invitations/gradual rollout if operational capacity is limited; do not promise guaranteed creator earnings or fixed bonuses.

## Required implementation phases

### Phase 1 — commercial and compliance foundation
- Choose the legal publisher/business entity and payout country.
- Publish privacy policy, terms, community standards, creator terms, refund policy and grievance/contact process.
- Choose an ad network and payment provider; configure verified merchant accounts.
- Add consent, age controls, reporting, moderation and admin audit logs.

### Phase 2 — Creator Monetization foundation
- Add creator/professional mode and a monetization dashboard.
- Track views, qualified views, watch time and content eligibility on the server.
- Add an auditable creator earnings ledger and admin review tools; no fake/demo balances.

### Phase 3 — launch monetization in stages
- Integrate ads and define the creator revenue pool and transparent share policy.
- Add Stars/gifts and creator subscriptions with verified purchases/refunds.
- Add payout provider, KYC/tax checks and reconciliation before cash withdrawals.

### Phase 4 — brand partnerships and advertiser tools
- Creator discovery, partnership requests, sponsored labels, business accounts and campaign manager.

## Current project status / blockers

- The Android app and starter Spring Boot API exist, but the API is not deployed publicly.
- There is no configured production database, HTTPS API domain, ad-network account, merchant/payment account, payout account or verified legal policy setup in this repository.
- The current backend does not implement ads, subscriptions, in-app purchases, gifts, creator earnings, payouts, advertiser campaigns or marketplace checkout.
- ChatGPT/GitHub changes and successful APK builds do not prove payment compliance or real-world device testing.
- Do not hardcode secrets, payment credentials, ad unit IDs or pretend balances. Use test mode until provider verification and security review are complete.

## Product principle

RAVIKO can offer multiple monetization paths, but launch them in stages. Clearly disclose every fee and creator share. Never guarantee income, sell fake engagement, or pay creators based on unverified views.
