# GoListGo public website

Static marketing and support pages for `golistgo.net`. This is independent of the authenticated browser application in `web/` served from `jslist.jobsheet.com.au`.

## Cloudflare Pages settings

- Repository: `jobsheet-aus/GoListGo`
- Production branch: `main`
- Framework: None
- Root directory: `golistgo-site` (or leave repository root unchanged and set output directory to `golistgo-site`)
- Build command: blank (or `exit 0`)
- Build output directory: `.` if root directory is `golistgo-site`; otherwise `golistgo-site`
- Custom domains: `golistgo.net` and `www.golistgo.net`

Repository renamed on 29 November 2026; verify Cloudflare Git integration before deployment.

## Release safety

- Migrate authentication, invitation handoff and verified Android App Links deliberately; retain legacy endpoints until compatibility is verified.
- This public site links to legacy hosted privacy/terms/account-deletion documents. Review those documents and replace links with verified first-party policy pages in a separate change.
- Google Play URL intentionally uses the existing Android application ID.
- The current logo is CSS approximation; replace it with approved branded artwork when a suitable source asset is integrated.
- Confirm an inbound support email address before advertising one.
