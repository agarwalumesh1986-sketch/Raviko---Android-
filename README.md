# Raviko---Android-
RAVIKO – Original Social Networking Android App built with Java, featuring posts, photos, friends, likes, comments and messaging.



## Android admin panel (0.4.9)

The Profile screen now includes **Admin Monetization Panel**. After the server administrator configures `RAVIKO_ADMIN_EMAIL`, the matching signed-in account can view the monetization overview and creator list, and change creator status to `under_review`, `eligible`, `restricted`, or `not_eligible`.

This panel is an administrative control surface only. It does not serve ads, calculate verified ad-network revenue, initiate bank transfers, or provide an advertiser self-service checkout. The server remains the authority for admin access.

## Monetization administration (development stage)

The API includes creator metrics and an administrator-only monetization API.

Configure the server environment variable `RAVIKO_ADMIN_EMAIL` to the exact email address of the administrator's registered Raviko account. Leave it unset until the correct account is verified. Admin routes remain disabled when it is blank.

Administrator API (all requests require the administrator's Bearer session token):

- `GET /api/admin/monetization/overview` — creator, payout-ledger and advertiser-campaign summary.
- `GET /api/admin/monetization/creators` — creator list and ledger totals.
- `PATCH /api/admin/monetization/creators/{creatorId}/status` — set `under_review`, `eligible`, `restricted`, or `not_eligible`.
- `POST /api/admin/monetization/earnings` — create an approved creator ledger entry, only for an eligible creator.
- `POST /api/admin/monetization/payouts/{ledgerId}/mark-paid` — record an externally completed payout with its reference.
- `GET/POST /api/admin/monetization/campaigns` — list or save advertiser campaign drafts.

Important: campaign drafts are not served ads, campaign budgets are not revenue, and ledger entries are not automatic payouts. Real ad serving/revenue requires an approved ad-network integration and reconciliation; real creator payouts require a verified payout provider or documented manual bank transfer. Never mark a payout paid before the transfer is completed. Creator eligibility and fraud review must be performed before enabling revenue sharing.
