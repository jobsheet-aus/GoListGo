# GoListGo

GoListGo is a straightforward list application for shopping lists,
to-do lists and discussion lists.

It provides a complete browser application with private online
lists and optional sharing. The native Android application also
supports account-free local lists and offline use.

GoListGo is operated by 21 TWELVE CONSULTING PTY LTD
(ACN 692 386 771).

## Public website and application

- Product website: https://golistgo.net
- Browser application: https://app.golistgo.net
- Support: https://golistgo.net/support.html
- Privacy Policy: https://golistgo.net/privacy.html
- Terms of Use: https://golistgo.net/terms.html
- Account deletion: https://golistgo.net/delete-account.html

The browser application and public website are live.
Browser production acceptance was completed on 5 December 2026.

Native Android alignment and the new Google Play release
are the next development phase.

## Browser features

- Named shopping, to-do and discussion lists
- Shopping quantities
- Item creation, editing, completion and deletion
- Manual list and item ordering
- Bulk completion controls with conditional undo
- Private online lists and optional sharing
- Email invitations and pending invitation management
- Shared-list membership and access management
- Sender blocking and unblocking
- Passwordless email verification
- Account settings and permanent account deletion
- Integrated support correspondence
- Responsive desktop and mobile layouts
- No advertising

## Architecture

The browser application uses React, TypeScript and Vite.

The native Android application uses Kotlin, Jetpack Compose and
Room. Android retains account-free local lists, explicit online
conversion and account-safe offline caching.

Supabase provides shared authentication, database, access control,
realtime and backend services.

The public website and browser application use Cloudflare hosting.

Online functionality is developed and verified in the browser
first, then aligned with native Android.

The overriding development principle is the simplest reliable
implementation, preserving security, data integrity and account
isolation.

## Browser development

From the repository root in Windows CMD:

    npm --prefix web run dev

Browser validation:

    npm --prefix web run build && npm --prefix web run lint && node --test web/tests/*.test.mjs

## Backend validation

    python tools/test_database.py && deno check supabase/functions && deno test --allow-env supabase/functions

The database regression utility uses a disposable local test
database. Hosted changes require deliberate deployment.

## Public website

The static public website is maintained in golistgo-site/.

    python tools/validate_website.py

See [website operations](golistgo-site/README.md).

## Android development

Minimum supported Android version: Android 8.0 (API 26).

    call release doctor && call release apk && call release install

Use release bundle to build the Google Play upload bundle.

See [Android release operations](docs/operations/android-release.md)
for signing and recovery requirements.

The permanent Android application ID is net.golistgo.app.
The legacy published application uses au.com.jobsheet.jsimplelist.

Local-only data does not automatically transfer between these
separately installed applications.

## Project documentation

- [Feature register](docs/FEATURES.md)
- [Changelog](CHANGELOG.md)
- [Project context](docs/chatgpt/GoListGo_CONTEXT.txt)
- [Development rules](docs/chatgpt/GoListGo_RULES.txt)

## Licence

Copyright © 2026 21 TWELVE CONSULTING PTY LTD.

GoListGo is currently released under the MIT Licence.

The copyright owner may choose different licensing terms for future versions. Existing versions already released under the MIT Licence remain available under those terms.
