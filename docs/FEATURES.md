# GoListGo feature register

This register distinguishes source implementation, automated
coverage, deployment and practical verification.

Discover actual tests and contracts rather than relying on
fixed record counts or historical test totals.

## Browser and shared backend

Browser production acceptance completed on 5 December 2026.
The browser application is the tested reference implementation
for shared online functionality.

| Feature | Implementation | Verification |
|---|---|---|
| Email OTP and session restoration | Implemented | Production desktop and mobile authentication passed |
| Display names and account settings | Implemented | Account workflow exercised |
| Account isolation | Implemented | Database regression and independent-account practical checks |
| Online list creation and discovery | Implemented | Production list operations passed |
| List selection and access withdrawal | Implemented | Immediate membership revocation verified |
| List renaming | Implemented | Ordinary list management verified |
| Item operations and quantities | Implemented | Desktop, mobile and shared editing verified |
| Bulk completion controls and undo | Implemented | Practical undo and collaborative editing passed |
| Bulk item deletion | Implemented | Included in ordinary list management |
| List deletion and leaving | Implemented | Server authority and access-reconciliation coverage |
| Manual personal list ordering | Implemented | Desktop and mobile practical checks passed |
| Item reordering | Implemented | Automated and practical checks passed |
| Private realtime reconciliation | Implemented | Same-account tabs and independent accounts verified |
| Mutation and request coordination | Implemented | Browser regression tests |
| Universal invitation email | Implemented | Actual production Gmail delivery verified |
| Invitation links and ordinary authentication | Implemented | Production onboarding and wrong-account checks passed |
| Pending invitations and recipient actions | Implemented | Production invitation acceptance verified |
| Owner invitation and membership management | Implemented | Creation, acceptance and immediate revocation verified |
| Sender blocking and unblocking | Implemented | Database regression coverage |
| Account deletion | Implemented | Database cleanup tests and practical mobile deletion passed |
| Support enquiries and correspondence | Implemented | Automated and practical testing completed |
| Support administration | Implemented | Administrative authority tests |
| Support unread indicators | Implemented | Database and practical support checks |
| Automatic support refresh | Implemented | Practical verification completed |
| Support email notifications | Implemented | Worker tests and actual delivery verified |
| Sanitised errors | Implemented | Shared semantic feedback presentation |
| Browser regression discovery | Implemented | Automatic Node test discovery |
| Responsive workspace | Implemented | Desktop and mobile acceptance passed |
| Mobile input and authentication layout | Implemented | Real-phone verification completed |
| Public sign-in information links | Implemented | Public resources deployed |

Practical acceptance is not a claim that every possible operation,
failure mode or device combination has been exhaustively tested.
Maintain existing regression coverage and investigate demonstrated
defects without introducing speculative complexity.

## Android

Android remains native and local-first. Browser release acceptance
is complete; native Android alignment is now the active development
phase.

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
| Google Play relaunch | Pending native Android alignment and release validation |

## Public website

Homepage, support page, Privacy Policy, Terms of Use and account
deletion page are implemented, validated and deployed.

Automated validation covers metadata, canonical URLs, internal
links, assets, sitemap and obsolete public references.

Public website: https://golistgo.net
Browser application: https://app.golistgo.net

Legacy URL retirement and redirect verification remain separate
maintenance considerations.

## Deployment checkpoint

Browser production acceptance: 5 December 2026.

Accepted browser source checkpoint: c4f36ba.

Hosted database migrations were reconciled on 4 December 2026,
including retirement of obsolete invitation-handoff authentication.

The replacement invitation backend, support infrastructure,
public website and browser application are deployed.

The final browser input refinement passed all discovered browser
regression tests, build and lint validation. The invitation
refinement also passed Edge Function checking and regression tests.

Discover current hosted migrations, functions and test coverage
from the actual project rather than relying on historical counts.

## Next development phase

Align native Android with the accepted browser workflows and
authoritative shared backend.

Preserve account-free local lists, explicit online conversion,
account isolation, durable local persistence and offline use.

Review the existing Android implementation before making changes.
Use this register and GoListGo_CONTEXT.txt to identify genuine
alignment work, rather than rebuilding already-correct functionality.

Browser feature development is closed for this release except
for demonstrated defects or necessary shared-backend compatibility
changes.
