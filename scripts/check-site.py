#!/usr/bin/env python3
"""Check the static GitHub Pages source with the Python standard library."""

import re
import sys
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlsplit


SITE = Path(__file__).resolve().parents[1] / "site"
SITE_URL = "https://bassam-alaraby.github.io/geeb/"
REPOSITORY = "https://github.com/bassam-alaraby/geeb"
RELEASES = f"{REPOSITORY}/releases/latest"
DOWNLOAD = f"{REPOSITORY}/releases/latest/download/geeb.apk"
SUPPORT = "https://paypal.me/BsamAlAraby"
CONTACT_EMAIL = "mailto:bassamalarabii@gmail.com"
HERO_LINKS = {"download-apk": DOWNLOAD, "support-geeb": SUPPORT}
EXTERNAL_LINKS = {
    REPOSITORY,
    RELEASES,
    f"{REPOSITORY}/releases/tag/v1.0.1",
    f"{REPOSITORY}/releases",
    f"{REPOSITORY}/issues",
    f"{REPOSITORY}/blob/main/SECURITY.md",
    *HERO_LINKS.values(),
    f"{REPOSITORY}/blob/main/LICENSE",
    f"{REPOSITORY}/blob/main/CONTRIBUTING.md",
    CONTACT_EMAIL,
}
CSS_URL = re.compile(r"url\(\s*['\"]?([^'\")]+)|@import\s+['\"]([^'\"]+)", re.I)
QUOTED_EXTERNAL_URL = re.compile(r"['\"`]\s*(?:[a-z][a-z0-9+.-]*:)?//", re.I)


class LandingPageParser(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids = set()
        self.links = set()
        self.hero_links = {}
        self.references = set()
        self.errors = []

    def handle_starttag(self, tag, attributes):
        attrs = dict(attributes)
        if element_id := attrs.get("id"):
            if element_id in self.ids:
                self.errors.append(f"Duplicate page ID: {element_id}")
            self.ids.add(element_id)
            if tag == "a" and element_id in HERO_LINKS:
                self.hero_links[element_id] = attrs.get("href")
        if "ping" in attrs or tag in {"base", "iframe", "object", "embed", "style"}:
            self.errors.append(f"Unexpected network-capable or inline markup: <{tag}>")
        if tag == "script" and not attrs.get("src"):
            self.errors.append("Expected scripts to be local files")
        if tag == "meta" and (
            attrs.get("property") == "og:image" or attrs.get("name") == "twitter:image"
        ):
            content = attrs.get("content") or ""
            if content.startswith(SITE_URL):
                self.references.add(content.removeprefix(SITE_URL))
            else:
                self.errors.append(f"Expected social image under {SITE_URL}, got {content}")
        for name in ("href", "src", "poster"):
            if value := attrs.get(name):
                if tag == "a" and name == "href" and value in EXTERNAL_LINKS:
                    self.links.add(value)
                    if value == SUPPORT and (
                        attrs.get("target") != "_blank"
                        or not {"noopener", "noreferrer"} <= set((attrs.get("rel") or "").split())
                    ):
                        self.errors.append("Support must open in a new tab with noopener and noreferrer")
                elif tag == "link" and attrs.get("rel") == "canonical" and name == "href" and value == SITE_URL:
                    continue
                else:
                    self.references.add(value)
        for source in (attrs.get("srcset") or "").split(","):
            if source.strip():
                self.references.add(source.split()[0])


def resolve_reference(value, source, anchors):
    url = urlsplit(value)
    relative = unquote(url.path)
    if url.scheme or url.netloc or relative.startswith(("/", "\\")):
        raise ValueError(f"expected a local relative reference, got {value}")
    target = (source.parent / relative).resolve() if relative else source
    if not target.is_relative_to(SITE) or not target.is_file():
        raise ValueError(f"missing site file {value}")
    if target == SITE / "index.html" and url.fragment and unquote(url.fragment) not in anchors:
        raise ValueError(f"missing page anchor {value}")
    return target


def main():
    index = SITE / "index.html"
    if not index.is_file():
        sys.exit(f"Missing GitHub Pages entry point: {SITE.name}/index.html")

    page = LandingPageParser()
    page.feed(index.read_text(encoding="utf-8"))
    page.close()
    for element_id, link in HERO_LINKS.items():
        if page.hero_links.get(element_id) != link:
            page.errors.append(f"#{element_id} must link to {link}")
    for link in sorted(EXTERNAL_LINKS - page.links):
        page.errors.append(f"Missing expected link: {link}")
    if not (SITE / ".nojekyll").is_file():
        page.errors.append(f"Missing {SITE.name}/.nojekyll")

    pending = [(value, index) for value in sorted(page.references)]
    checked = set()
    while pending:
        value, source = pending.pop()
        try:
            target = resolve_reference(value, source, page.ids)
        except ValueError as error:
            page.errors.append(f"{source.name}: {error}")
            continue
        if target in checked:
            continue
        checked.add(target)
        if target.suffix in {".css", ".js"}:
            contents = target.read_text(encoding="utf-8")
            if QUOTED_EXTERNAL_URL.search(contents):
                page.errors.append(f"{target.name}: unexpected external URL")
            elif target.suffix == ".css":
                pending.extend(((url or imported).strip(), target) for url, imported in CSS_URL.findall(contents))

    if page.errors:
        sys.exit("\n".join(sorted(set(page.errors))))
    print("PASS: GitHub Pages files, anchors, external links, and local-only assets verified.")


if __name__ == "__main__":
    main()
