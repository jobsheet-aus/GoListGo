# GoListGo Changelog

This document records significant user-facing changes to GoListGo (formerly JSimpleList).

## Browser-first relaunch - 5 December 2026

### Browser application

- Complete responsive desktop and mobile workspace
- Modular authentication, list state and mutation handling
- Manual personal list ordering and atomic item reordering
- Bulk completion controls and conditional undo
- List deletion and shared-list departure
- Account settings and required display names
- Permanent account deletion
- Account-safe asynchronous reconciliation
- Independent realtime identity for each browser instance
- Corrected bulk completion undo against hosted database behaviour
- Centralised semantic feedback and consistent success, warning and error presentation
- Compact desktop workspace with independently scaled secondary and authentication interfaces
- Consistent action menu typography and component styling
- Shopping as the default new-list type
- Mobile authentication positioning and appropriate keyboard input attributes

### Invitations and sharing

- Universal invitation email
- Supplementary Android push where applicable
- Ordinary verified-email authentication
- Pending invitations, acceptance and decline
- Owner invitation management and member removal
- Sender blocking and unblocking
- Server-enforced sending limits and expiry
- Verified sender and recipient authority
- Dedicated invitation workspace with compact navigation
- Simplified invitation email presentation and date-only expiry display
- Retirement of obsolete invitation-handoff authentication
- Immediate realtime membership withdrawal

### Support

- Authenticated support enquiries and correspondence
- Administrative inbox, replies and enquiry management
- Account-specific restrictions
- Idempotent submissions
- Independent read receipts and unread indicators
- Automatic correspondence refresh
- Durable queued email notifications

### Website and infrastructure

- Independent public website and browser domains
- Updated branding, support and legal documents
- Canonical URLs, sitemap and website validation
- Shared outbound email identity
- Incoming email reply rejection
- Shared Edge Function CORS and Firebase infrastructure
- Reproducible Edge Function dependency locking
- Hosted PostgreSQL backup utility
- Support administration and scheduler utilities

### Android

- Independent application identity and signing infrastructure
- Existing account and backend continuity
- Durable ordinary item-mutation persistence foundation
- Replacement workflow alignment remains outstanding
- New Google Play listing remains outstanding
- Local-only data does not automatically migrate

The public website and browser application are deployed.
Desktop and mobile browser production acceptance was completed
on 5 December 2026.

Practical verification included authentication, list operations,
ordering, undo, independent-account sharing, realtime updates,
membership withdrawal, wrong-account invitation handling,
support and account deletion.

Native Android replacement workflow alignment remains outstanding.

Historical releases below retain their original product and
infrastructure references.

## 2.1 — 12 October 2026

- Published under the original Android application ID (version code 9)
- GoListGo branding, new artwork and public website
- List navigation and refresh improvements
- Release optimisation and resource shrinking

## 2.0 — Historical release

### Added

* User-named lists
* To-do, Shopping, and Discussion list types
* Optional JSimpleList accounts for online features
* Private online list sync
* Private sharing between JSimpleList users
* Browser access for online lists
* Email invitation onboarding for new users
* Android push notifications for sharing events
* Account deletion
* Shared-list ownership and member access
* Offline caching of online and shared lists
* Remember last active list
* Bulk uncheck with Undo
* Safe online item deletion using tombstones
* Realtime refresh signalling between clients
* Shared-item creator and editor attribution support

### Changed

* JSimpleList is now local-first rather than strictly local-only
* Signing in does not automatically upload existing local lists
* Lists become online only through an explicit user action
* Fixed To-do and Shopping tabs have been replaced by user-managed lists
* The current list can be changed by horizontal swipe or Manage lists
* Shared lists are marked with a chain/link indicator
* Completed items remain below incomplete items
* Item descriptions now place the cursor at the end when editing
* Shopping quantity fields select the existing value for quick replacement
* Account and sharing controls have been reorganised around a single signed-in account per device
* List sharing and account deletion are separate operations
* Invitation delivery now distinguishes active Android users, existing users and new recipients

### Browser

* Online lists can be opened at jslist.jobsheet.com.au
* Browser users can sign in with the same JSimpleList account used on Android
* Shared and self-online lists appear in the browser
* Browser item add, edit, complete, uncheck, and delete operations sync with Android
* Browser list rename is supported
* Browser bulk uncheck is supported

### Privacy and networking

* Local-only use still requires no account
* Online features use Supabase-backed account, list, sharing and sync services
* Sharing invitations may use email
* Android sharing notifications may use Firebase Cloud Messaging
* JSimpleList continues to contain no advertising or analytics

### Upgrade notes

* Existing JSimpleList 1.1 To-do and Shopping data is migrated into the 2.0 Room database
* Existing descriptions, quantities, completed states and order are intended to be preserved
* Existing font scale is retained
* A Google Play-signed 1.1 → 2.0 upgrade test was subsequently completed successfully

## 1.1 — 21 August 2026
Classic local-only release.

This release is preserved as a historical download for users who want the original local-only JSimpleList experience.

Archived production APK:
`JSimpleList-1.1-play-signed.apk`

APK SHA-256:
`12bb47cfe832d57003490634d51bfc70b201e6f7ca9281998d4545af75a3f8b1`

### Added

* Updated compact list-entry controls
* About screen showing version and build date
* GitHub and privacy-policy links
* Bundled JSimpleList branding and Manrope font

### Changed

* Quantity entry controls refined for Shopping lists
* General UI and release polish

## 1.0

Initial public JSimpleList release.

### Included

* Fixed To-do list
* Fixed Shopping list
* Shopping quantities
* Add, edit, complete, uncheck, and delete items
* Completed items displayed below incomplete items
* Pinch-to-resize list text
* Local persistence
* No account
* No advertising
* No analytics
* No server connection
