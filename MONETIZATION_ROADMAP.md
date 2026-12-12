# RAVIKO monetization plan

This is a product roadmap, not a statement that payments or advertising are already live. Do not show earnings or payouts until a real provider integration and server-side verification are in place.

## Revenue streams for RAVIKO

1. **In-app advertising (platform revenue)**
   - Integrate a supported mobile ad network such as Google AdMob after the app has a privacy policy, consent flow, ad placement rules and production build.
   - Start with optional rewarded ads and limited native/banner placements; avoid disruptive ads in private chats or around sensitive content.
   - Keep ad frequency caps and an ad-free paid tier.
   - Never click or ask users to click ads. Ad revenue is paid by the ad network to the app publisher, not automatically to the person who posted.

2. **Creator content earnings**
   - Reels/video, photo and text posts can become eligible for creator rewards only after a real funding model exists.
   - Build creator analytics, eligible-content status, earnings ledger, payout history and admin review.
   - Fund creator payouts from an explicitly defined revenue-share pool (e.g. eligible ad revenue); do not promise fixed earnings or copy Meta's eligibility rules.
   - Add originality, copyright, community-standard and fraud checks before paying.

3. **Virtual gifts / RAVIKO Stars**
   - Users may purchase gift credits and send gifts during live streams or on eligible posts.
   - Maintain a server-side credit ledger and immutable transaction history.
   - Define creator share, platform fee, refunds, chargebacks and minimum payout before launch.
   - Prevent self-gifting, bot activity and fake engagement. Do not use the name or branding of Facebook Stars.

4. **Subscriptions**
   - Monthly creator subscriptions for exclusive posts, videos, subscriber badges and private groups.
   - Optional RAVIKO Premium subscription for ad-free use and extra product features.
   - Use Google Play Billing for digital features sold inside the Android app, subject to current Play policies; implement server-side purchase-token verification and subscription lifecycle handling.

5. **Sponsored posts and business advertising**
   - Business accounts can create paid campaigns with audience, budget, schedule and creative.
   - Add clear “Sponsored” labels, ad review, reporting, targeting safeguards, campaign billing and advertiser analytics.
   - Keep paid placement distinct from organic feed ranking.

6. **Brand collaborations**
   - Creator/business discovery directory, collaboration requests, offer terms, deliverables and disclosure labels.
   - Payments and dispute handling require a secure backend and verified payment provider.

7. **Marketplace and paid services (later phase)**
   - Local business listings, promoted listings, lead generation and optional transaction fees.
   - Seller verification, prohibited-item controls, refunds, tax and consumer-protection workflows.

## Required implementation phases

### Phase 1 — commercial and compliance foundation
- Choose the legal publisher/business entity and payout country.
- Publish privacy policy, terms, community standards, creator terms, refund policy and grievance/contact process.
- Choose an ad network and payment provider; configure verified merchant accounts.
- Add consent, age controls, reporting, moderation and admin audit logs.

### Phase 2 — first revenue
- AdMob integration with consent and frequency caps.
- RAVIKO Premium subscription using Google Play Billing.
- Server-side purchase validation, entitlement state, cancellation/refund handling.

### Phase 3 — creator economy
- Creator dashboard and content eligibility checks.
- Gift credits, creator balances, payout ledger and admin reconciliation.
- KYC/tax documentation and verified bank/UPI payout provider before cash payouts.

### Phase 4 — advertiser and marketplace tools
- Business accounts, ad campaign manager, sponsored feed placements, brand deals and marketplace.

## Current project status / blockers

- The Android app and starter Spring Boot API exist, but the API is not deployed publicly.
- There is no configured production database, HTTPS API domain, ad-network account, merchant/payment account, payout account or verified legal policy setup in this repository.
- The current backend does not implement ads, subscriptions, in-app purchases, gifts, creator earnings, payouts, advertiser campaigns or marketplace checkout.
- ChatGPT/GitHub changes and successful APK builds do not prove payment compliance or real-world device testing.
- Do not hardcode secrets, payment credentials, ad unit IDs or pretend balances. Use test mode until provider verification and security review are complete.

## Product principle

RAVIKO can offer multiple monetization paths, but launch them in stages. Clearly disclose every fee and creator share. Never guarantee income, sell fake engagement, or pay creators based on unverified views.
