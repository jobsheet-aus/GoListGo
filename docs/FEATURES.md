# GoListGo feature register

This register distinguishes source implementation, automated
coverage, deployment and practical verification.

Discover actual tests and contracts rather than relying on
fixed record counts or historical test totals.

## Browser and shared backend

| Feature | Implementation | Verification |
|---|---|---|
| Email OTP and session restoration | Implemented | Production authentication checks |
| Display names and account settings | Implemented | Final account persistence checks |
| Account isolation | Implemented | Access and database regression tests |
| Online list creation and discovery | Implemented | Conversion and concurrency tests |
| List selection and access withdrawal | Implemented | Reconciliation and revocation tests |
| List renaming | Implemented | Owner and member acceptance checks |
| Item operations and quantities | Implemented | Multi-account integration checks |
| Bulk completion controls and undo | Implemented | Conditional undo acceptance checks |
| Bulk item deletion | Implemented | Confirmation and sync checks |
| List deletion and leaving | Implemented | Server authority and withdrawal checks |
| Manual personal list ordering | Implemented | Browser and database tests |
| Item reordering | Implemented | Browser reorder tests and practical checks |
| Private realtime reconciliation | Implemented | Access and database tests |
| Mutation and request coordination | Implemented | Browser regression tests |
| Universal invitation email | Implemented | Hosted delivery tested |
| Invitation links and ordinary authentication | Implemented | Route tests and production onboarding checks |
| Pending invitations and recipient actions | Implemented | Database lifecycle and concurrency tests |
| Owner invitation and membership management | Implemented | Database and Edge Function tests |
| Sender blocking and unblocking | Implemented | Database regression tests |
| Account deletion | Implemented | Database cleanup and Edge Function tests |
| Support enquiries and correspondence | Implemented | Automated and practical testing |
| Support administration | Implemented | Administrative authority tests |
| Support unread indicators | Implemented | Database regression tests |
| Automatic support refresh | Implemented | Final practical verification outstanding |
| Support email notifications | Implemented | Worker tests and actual delivery verified |
| Sanitised errors | Implemented in current workflows | Review unexpected acceptance failures |
| Browser regression discovery | Implemented | Automatic Node test discovery |
| Responsive workspace | Implemented | Desktop and mobile acceptance checks |
| Public sign-in information links | Implemented | Production destination checks |

## Android

Android remains native and local-first. Align replacement online
functionality after browser release and acceptance.

| Feature | Status / remaining work |
|---|---|
| Account-free local lists | Implemented; preserve |
| Local persistence and offline caching | Implemented; retest |
| Email OTP and session restoration | Implemented; align and retest |
| Account isolation | Implemented; repeat account-switching tests |
| Explicit online conversion | Implemented |
| List and item operations | Existing implementation; align contracts |
| Bulk uncheck and undo | Implemented; retest |
| Manual list ordering | Alignment outstanding |
| Item reordering | Durable Room foundation; complete move semantics |
| General mutation durability | Foundation implemented; integration outstanding |
| Invitations and membership | Replacement alignment outstanding |
| Sender blocking | Alignment outstanding |
| Display name | Implemented; align presentation |
| Account deletion | Implemented; retest local cleanup |
| Push notifications | Existing FCM; replacement integration testing outstanding |
| Support correspondence | Alignment outstanding |
| New package App Links | Production verification outstanding |
| Google Play relaunch | Deferred until browser release |

## Public website

Homepage, support page, Privacy Policy, Terms of Use and account
deletion page are implemented and locally reviewed.

Automated validation covers metadata, canonical URLs, internal
links, assets, sitemap and obsolete public references.

Production routing, HTTPS and external destinations remain
subject to verification.

## Deployment checkpoint

All local database migrations matched hosted migration history
on 4 December 2026.

The replacement invitation backend and support infrastructure
are deployed.

Latest invitation email presentation and legacy handoff CORS
changes are committed locally but not deployed.

The completed browser application and public website await
production release.

## Release acceptance

Verify authentication, invitations, multi-account isolation,
membership changes, ordering, completion undo, mobile
interactions, support refresh and permanent account deletion
using a disposable account.

Retain legacy compatibility only where deliberate and safe.
Retire obsolete invitation authentication mechanisms.
