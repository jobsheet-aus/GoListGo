# GoListGo feature register

This register tracks current source implementation, automated coverage and practical verification independently. Implemented does not mean deployed. Historical tests are not evidence that replacement workflows have been verified. Update this register at cohesive development checkpoints; discover actual tests and contracts rather than relying on fixed counts.

| Feature | Browser implementation | Android implementation | Automated coverage | Practical verification / outstanding work |
|---|---|---|---|---|
| Account-free local lists | Not applicable | Implemented | Room/upgrade coverage to review | Historical device persistence and upgrade proven |
| Email OTP and session restoration | Implemented | Implemented | Review current coverage | Browser OTP on new sender tested; Android historical session tests |
| Account isolation | Implemented | Implemented | Access reconciliation and database tests | Repeat account switching on both clients |
| Online list discovery and creation | Implemented | Implemented, including explicit local conversion | Database conversion/concurrency and reconciliation tests | Repeat with two accounts |
| List selection and access withdrawal | Implemented | Implemented | Reconciliation and revocation tests | Repeat realtime removal/deletion tests |
| List renaming | Implemented; review UI authority | Implemented | Review current coverage | Verify owner and member rename |
| Item creation, editing, deletion, completion and quantity | Implemented | Implemented | Review current coverage | Historical browser/Android sync proven; repeat concurrency tests |
| Bulk uncheck | Implemented | Implemented | Review current coverage | Repeat on both clients |
| Undo bulk uncheck | Outstanding | Implemented | Review current coverage | Verify conservative undo under concurrent edits |
| Bulk item deletion | Implemented | Verify current source | Review current coverage | Verify confirmation and sync |
| List deletion and leaving shared lists | Outstanding | Implemented | Review current coverage | Verify server-first authority and withdrawal |
| Manual list ordering | Outstanding | Outstanding | Outstanding | Design shared behaviour |
| Item reordering | Outstanding | Implemented with durable Room outbox; server move protocol incomplete | Existing reorder coverage to review | Historical single-device/offline tests passed; concurrent moves outstanding |
| Private realtime list/account reconciliation | Implemented | Implemented | Access and database regression tests | Repeat two-account realtime tests |
| General mutation concurrency and retry | Partial | Partial; reorder outbox durable | Review current coverage | Browser stale mutation responses and Android durable ordinary-write retries outstanding |
| Universal invitation email and supplementary push | Outstanding UI | Alignment outstanding | Replacement database and Edge Function tests passed locally | Backend undeployed; verify hosted Resend and FCM |
| Invitation link and ordinary authentication | Outstanding | Alignment outstanding | Outstanding client tests | Existing/new recipient, matching/wrong account and expired links |
| Pending invitations, accept and decline | Outstanding | Legacy UI; alignment outstanding | Replacement database tests | Verify new workflow on both clients |
| Owner invite, resend, cancel and member removal | Outstanding | Partial; replacement alignment outstanding | Replacement database and delivery tests | Verify delivery states and expiry presentation |
| Sender blocking and unblocking | Outstanding | Outstanding | Replacement database tests | Verify cancellation and retained membership |
| Profile display name | Outstanding | Implemented | Review current coverage | Verify shared presentation |
| Account deletion | Outstanding | Implemented | Database private-record cleanup tests | Verify hosted deletion and account-scoped cleanup |
| Notifications | Outstanding design | FCM implemented; replacement alignment outstanding | Shared Firebase tests | Historical push proven; replacement hosted delivery outstanding |
| Sanitised error presentation and shared validation | Partial | Review | Outstanding browser coverage | Remove raw server errors and duplicate validators |
| Browser regression test discovery | Explicit filename currently | Not applicable | Existing Node tests | Switch to automatic discovery |

Intentional differences: Android remains native Kotlin with Room, account-free local lists, offline caching and native interactions. Browser exposes online-backed lists and is a complete application in its own right. Shared online authority resides in Supabase.

Deployment: the replacement invitation backend is locally implemented and tested, not deployed. Browser and Android replacement invitation workflows are not complete. Consult the context document for cutover and infrastructure requirements.
