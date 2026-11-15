"""Fallback / builds source: https://mlbbhub.com

robots.txt (Nov 2026) allows normal pages and /api/stats but disallows the rest of /api/.
We check robots.txt at runtime and only touch allowed URLs, with a delay between requests.

- Stats fallback:  GET /api/stats?rank=mythical_glory  (JSON, percentages)
- Builds:          GET /heroes/<slug>  (Next.js page; build data is embedded in the
                   `self.__next_f.push([1, "..."])` script chunks)
"""
from __future__ import annotations

import json
import re
import time

import httpx

from .official import SourceError

_FLIGHT_RE = re.compile(r'self\.__next_f\.push\(\[1,("(?:[^"\\]|\\.)*")\]\)')


def flight_text(html: str) -> str:
    """Join the Next.js flight chunks embedded in a page into one decoded string."""
    return "".join(json.loads(m.group(1)) for m in _FLIGHT_RE.finditer(html))


def grab_json_after(text: str, key: str) -> object | None:
    """Return the JSON array/object that immediately follows `key` (e.g. '"builds":')."""
    i = text.find(key)
    if i < 0:
        return None
    start = i + len(key)
    if start >= len(text) or text[start] not in "[{":
        return None
    depth, in_str, esc = 0, False, False
    for k in range(start, len(text)):
        ch = text[k]
        if in_str:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
            continue
        if ch == '"':
            in_str = True
        elif ch in "[{":
            depth += 1
        elif ch in "]}":
            depth -= 1
            if depth == 0:
                return json.loads(text[start:k + 1])
    return None


def parse_robots(text: str) -> list[tuple[bool, str]]:
    """Rules for `User-agent: *` as (allow, path_prefix). Python's urllib.robotparser uses
    first-match, which misreads files that start with `Allow: /`, so we do longest-match (RFC 9309)."""
    rules, active, in_group_header = [], False, False
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if ":" not in line:
            continue
        key, val = (s.strip() for s in line.split(":", 1))
        key = key.lower()
        if key == "user-agent":
            if not in_group_header:
                active = False
            active = active or val == "*"
            in_group_header = True
            continue
        in_group_header = False
        if active and key in ("allow", "disallow") and val:
            rules.append((key == "allow", val))
    return rules


def robots_allows(rules: list[tuple[bool, str]], path: str) -> bool:
    best_len, allowed = -1, True
    for allow, prefix in rules:
        if path.startswith(prefix) and (len(prefix) > best_len or (len(prefix) == best_len and allow)):
            best_len, allowed = len(prefix), allow
    return allowed


def parse_hero_page(html: str) -> dict:
    """Extract {'builds': [...], 'build_patch', 'current_patch', 'stale'} from a hero page."""
    text = flight_text(html)
    key = '"builds":[{"slot"'
    i = text.find(key)
    if i < 0:
        return {"builds": [], "build_patch": None, "current_patch": None, "stale": False}
    builds = grab_json_after(text[i:], '"builds":') or []
    window = text[max(0, i - 600):i]
    def last(pattern: str) -> str | None:
        found = re.findall(pattern, window)
        return found[-1] if found else None
    return {
        "builds": builds,
        "build_patch": last(r'"patch":"([\d.]+)"'),
        "current_patch": last(r'"currentPatch":"([\d.]+)"'),
        "stale": last(r'"stalePatch":(true|false)') == "true",
    }


class HubClient:
    def __init__(self, cfg: dict):
        self.hcfg = cfg["mlbbhub"]
        self.cfg = cfg
        self.http = httpx.Client(base_url=self.hcfg["base"], timeout=30,
                                 headers={"User-Agent": self.hcfg["user_agent"]}, follow_redirects=True)
        self._robots: list[tuple[bool, str]] | None = None
        self._last = 0.0

    def close(self) -> None:
        self.http.close()

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()

    def _allowed(self, path: str) -> bool:
        if self._robots is None:
            r = self.http.get("/robots.txt")
            self._robots = parse_robots(r.text if r.status_code == 200 else "")
        return robots_allows(self._robots, path)

    def _get(self, path: str, params: dict | None = None) -> httpx.Response:
        if not self._allowed(path):
            raise SourceError(f"robots.txt disallows {path}")
        wait = self.hcfg["request_delay_s"] - (time.monotonic() - self._last)
        if wait > 0:
            time.sleep(wait)
        r = self.http.get(path, params=params)
        self._last = time.monotonic()
        if r.status_code != 200:
            raise SourceError(f"HTTP {r.status_code} for {path}")
        return r

    def stats(self) -> dict:
        want = self.cfg["bracket"]["hub_rank"]
        data = self._get("/api/stats", {"rank": want, "period": str(self.cfg["period_days"])}).json()
        if data.get("rank") != want:
            # Never silently accept All-Ranks numbers.
            raise SourceError(f"mlbbhub returned rank={data.get('rank')!r}, expected {want!r}")
        return data

    def hero_page(self, slug: str) -> dict:
        return parse_hero_page(self._get(f"/heroes/{slug}").text)
