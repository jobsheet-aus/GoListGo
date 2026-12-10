# GoListGo public website

Static public website for GoListGo, independent of the authenticated
browser application in `web/`.

## Public domains

- https://golistgo.net — canonical public website
- https://www.golistgo.net — alternate public website address
- https://app.golistgo.net — authenticated browser application

## Website contents

- `index.html` — product information and application entry point
- `support.html` — public help and support instructions
- `privacy.html` — Privacy Policy
- `terms.html` — Terms of Use
- `delete-account.html` — account deletion instructions
- `styles.css` — shared website styling
- `assets/` — shared branding assets
- `robots.txt` — search engine crawling instructions
- `sitemap.xml` — public website sitemap

## Local development

From the repository root:

    python -m http.server 8766 --bind 127.0.0.1 --directory golistgo-site

Open http://127.0.0.1:8766 in a browser.

The website requires no build process, package installation or
JavaScript runtime.

## Public URL routing

Cloudflare Pages serves public HTML pages using extensionless URLs.
For example, `support.html` is served at `/support`.

Canonical tags, internal navigation and sitemap entries must use
the final public URLs rather than physical HTML filenames.

Existing `.html` URLs remain accessible through permanent redirects.

The website validator resolves extensionless routes to their
corresponding local HTML files.

Python's basic HTTP server does not reproduce Cloudflare Pages
extensionless routing. For local preview, individual HTML files
can be opened directly by filename.

## Validation

From the repository root:

    python tools/validate_website.py

The validation utility automatically discovers public HTML pages and
checks page metadata, canonical URLs, internal links, referenced assets,
fragment identifiers, sitemap completeness and obsolete public references.

Run validation after website changes and before deployment.

Live external destinations, HTTPS and Cloudflare routing are verified
separately during production acceptance testing.

## Cloudflare Pages settings

- Repository: `jobsheet-aus/GoListGo`
- Production branch: `main`
- Framework: None
- Root directory: `golistgo-site`
- Build command: blank
- Build output directory: `.`
- Custom domains: `golistgo.net` and `www.golistgo.net`

Alternatively, retain the repository root as the root directory
and configure `golistgo-site` as the build output directory.

## Support

Support correspondence is handled through the authenticated
GoListGo application.

Users sign in and select Support from the Account menu.

The public website does not advertise an inbound support mailbox
or provide an anonymous enquiry form.

## Maintenance

- Keep public product information consistent with actual application behaviour
- Keep legal disclosures consistent with actual data handling practices
- Use the shared stylesheet and branding assets across all pages
- Maintain consistent header and footer navigation
- Update the sitemap when public pages are added or removed
- Update legal effective dates when substantive provisions change
- Do not advertise Android installation until the new application is released

## Deployment verification

- Confirm Cloudflare repository integration and build settings
- Confirm HTTPS on all public domains
- Verify canonical domain handling
- Verify public pages, internal links and branding assets
- Verify application entry links
- Verify account deletion instructions against the production application
- Verify desktop and mobile presentation

Do not push or deploy production changes without explicit approval.