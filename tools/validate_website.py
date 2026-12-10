from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urljoin, urlsplit
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1] / "golistgo-site"
ORIGIN = "https://golistgo.net"
SITEMAP_NAMESPACE = "http://www.sitemaps.org/schemas/sitemap/0.9"

errors = []


class PageParser(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.references = []
        self.ids = set()
        self.canonicals = []
        self.descriptions = []
        self.title = ""
        self.in_title = False

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)

        if attrs.get("id"):
            self.ids.add(attrs["id"])

        if tag == "title":
            self.in_title = True

        if tag == "meta":
            if attrs.get("name", "").lower() == "description":
                self.descriptions.append(attrs.get("content", ""))

        if tag == "link":
            if "canonical" in attrs.get("rel", "").lower().split():
                self.canonicals.append(attrs.get("href", ""))

        for attribute in ("href", "src"):
            if attrs.get(attribute):
                self.references.append(attrs[attribute])

    def handle_endtag(self, tag):
        if tag == "title":
            self.in_title = False

    def handle_data(self, data):
        if self.in_title:
            self.title += data


def report(message):
    errors.append(message)


def public_url(path):
    relative = path.relative_to(ROOT).as_posix()

    if path.name == "index.html":
        return ORIGIN + "/" + relative.removesuffix("index.html")

    return ORIGIN + "/" + relative.removesuffix(".html")


pages = {}

for path in sorted(ROOT.rglob("*.html")):
    parser = PageParser()
    content = path.read_text(encoding="utf-8-sig")
    parser.feed(content)
    parser.close()
    pages[path.resolve()] = parser

    relative = path.relative_to(ROOT)

    if not parser.title.strip():
        report(f"{relative}: missing page title")

    if (
        len(parser.descriptions) != 1
        or not parser.descriptions[0].strip()
    ):
        report(f"{relative}: missing or duplicate description")

    if parser.canonicals != [public_url(path)]:
        report(f"{relative}: incorrect or missing canonical URL")

    for obsolete in (
        "jslist.jobsheet.com.au",
        "jsimplelist",
        "support [at] jobsheet.com.au",
    ):
        if obsolete in content.lower():
            report(f"{relative}: obsolete reference: {obsolete}")


if not pages:
    report("No public HTML pages found")


reference_count = 0

for path, parser in pages.items():
    relative = path.relative_to(ROOT)

    for reference in parser.references:
        reference_count += 1

        url = urlsplit(
            urljoin(public_url(path), reference)
        )

        if url.scheme not in ("http", "https"):
            continue

        if url.netloc.lower() not in (
            "golistgo.net",
            "www.golistgo.net",
        ):
            continue

        target = (
            ROOT / unquote(url.path).lstrip("/")
        ).resolve()

        if not target.is_relative_to(ROOT.resolve()):
            report(f"{relative}: invalid reference: {reference}")
            continue

        if target.is_dir():
            target = (target / "index.html").resolve()
        elif not target.is_file():
            candidate = target.with_name(
                target.name + ".html"
            ).resolve()

            if candidate.is_file():
                target = candidate

        if not target.is_relative_to(ROOT.resolve()):
            report(f"{relative}: invalid reference: {reference}")
            continue

        if not target.is_file():
            report(f"{relative}: missing target: {reference}")
            continue

        if target in pages:
            expected_url = urlsplit(public_url(target))

            if (
                url.scheme != expected_url.scheme
                or url.netloc.lower() != expected_url.netloc
                or url.path != expected_url.path
            ):
                report(
                    f"{relative}: non-canonical page reference: "
                    f"{reference}"
                )

        if url.fragment and target in pages:
            if unquote(url.fragment) not in pages[target].ids:
                report(f"{relative}: missing fragment: {reference}")


try:
    sitemap = ET.parse(ROOT / "sitemap.xml")

    locations = [
        element.text.strip()
        for element in sitemap.findall(
            f".//{{{SITEMAP_NAMESPACE}}}loc"
        )
        if element.text
    ]

    expected = {public_url(path) for path in pages}
    actual = set(locations)

    if len(locations) != len(actual):
        report("Sitemap contains duplicate URLs")

    for url in sorted(expected - actual):
        report(f"Sitemap missing: {url}")

    for url in sorted(actual - expected):
        report(f"Sitemap contains unexpected URL: {url}")

except (ET.ParseError, OSError) as exc:
    report(f"Invalid sitemap: {exc}")


robots_path = ROOT / "robots.txt"

if not robots_path.is_file():
    report("robots.txt is missing")
else:
    robots = robots_path.read_text(encoding="utf-8-sig")

    if f"Sitemap: {ORIGIN}/sitemap.xml" not in robots.splitlines():
        report("robots.txt does not reference the sitemap")


if errors:
    for error in errors:
        print(f"ERROR: {error}")

    print(f"\nWebsite validation failed: {len(errors)} errors")
    raise SystemExit(1)


print(f"Validated {len(pages)} HTML pages")
print(f"Checked {reference_count} link and asset references")
print("Page metadata valid")
print("Canonical URLs valid")
print("Internal links and referenced assets valid")
print("Sitemap and robots.txt valid")
print("No obsolete public references found")
print("Website validation passed")