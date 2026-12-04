"""Official source: https://www.mobilelegends.com/rank

How it works (found by inspecting the page, Nov 2026):
- The page is a React app. Its data comes from POST api.gms.moontontech.com/api/gms/source/2669606/<id>.
- Requests carry an `authorization` signature header made by the page's own JavaScript.
- We open the real page in headless Chromium, copy the headers from the page's first request,
  and send the same kind of query through the same browser session (same cookies), slowly.
- Filters: bigrank 5 Epic, 6 Legend, 7 Mythic, 8 Mythical Honor, 9 Mythical Glory+, 101 = ALL (never used) ; match_type 0 = counters, 1 = compatibility (synergy).

This module only fetches raw records. Turning them into our schema happens in transform.py.
"""
from __future__ import annotations

import json
import time
from typing import Any

SIGN_HEADERS = ("authorization", "x-actid", "x-appid", "x-lang", "content-type")

HERO_FIELDS = [
    "hero_id",
    "hero.data.name",
    "hero.data.sortlabel",
    "hero.data.roadsortlabel",
    "hero.data.speciality",
    "hero.data.head",
]


class SourceError(RuntimeError):
    pass


class OfficialClient:
    """Use as a context manager: `with OfficialClient(cfg) as c: c.heroes()`."""

    def __init__(self, cfg: dict):
        self.cfg = cfg
        self.ocfg = cfg["official"]
        self._headers: dict[str, str] = {}
        self._pw = self._browser = self._ctx = None

    # ----- lifecycle -----
    def __enter__(self) -> "OfficialClient":
        from playwright.sync_api import sync_playwright  # imported lazily so tests don't need browsers

        self._pw = sync_playwright().start()
        self._browser = self._pw.chromium.launch()
        self._ctx = self._browser.new_context()
        page = self._ctx.new_page()

        def on_request(req):
            if "api/gms/source" in req.url and "authorization" in req.headers and not self._headers:
                self._headers.update({k: v for k, v in req.headers.items() if k.lower() in SIGN_HEADERS})

        page.on("request", on_request)
        page.goto(self.ocfg["rank_page"], wait_until="networkidle", timeout=self.ocfg["timeout_s"] * 1000)
        page.wait_for_timeout(1000)
        if not self._headers:
            self.close()
            raise SourceError("rank page loaded but made no signed API request (layout changed?)")
        return self

    def __exit__(self, *exc) -> None:
        self.close()

    def close(self) -> None:
        for obj, meth in ((self._browser, "close"), (self._pw, "stop")):
            try:
                if obj:
                    getattr(obj, meth)()
            except Exception:
                pass
        self._browser = self._pw = self._ctx = None

    # ----- generic paged query -----
    def query(self, source_id: str, filters: list, sorts: list, fields: list | None = None) -> list[dict]:
        url = f"{self.ocfg['api_base']}/{source_id}"
        size = self.ocfg["page_size"]
        out: list[dict] = []
        page_index = 1
        while True:
            body: dict[str, Any] = {"pageSize": size, "pageIndex": page_index, "filters": filters, "sorts": sorts}
            if fields:
                body["fields"] = fields
            resp = self._ctx.request.post(url, data=json.dumps(body), headers=self._headers,
                                          timeout=self.ocfg["timeout_s"] * 1000)
            if not resp.ok:
                raise SourceError(f"HTTP {resp.status} from {url}")
            payload = resp.json()
            if payload.get("code") != 0:
                raise SourceError(f"API error from {url}: {payload.get('code')} {payload.get('message')}")
            data = payload.get("data") or {}
            records = data.get("records") or []
            out.extend(records)
            total = int(data.get("total") or 0)
            if not records or len(out) >= total:
                return out
            page_index += 1
            if page_index > 50:
                raise SourceError("too many pages; refusing to loop")
            time.sleep(self.ocfg["request_delay_s"])

    # ----- specific datasets -----
    def heroes(self) -> list[dict]:
        sorts = [{"data": {"field": "hero_id", "order": "asc"}, "type": "sequence"}]
        return self.query(self.ocfg["heroes_source"], [], sorts, HERO_FIELDS)

    def rank_records(self, match_type: int, bigrank: str | None = None) -> list[dict]:
        """Per-hero stats for one rank bracket (default Glory+) with top/bottom-5 counters (0) or teammates (1)."""
        period = str(self.cfg["period_days"])
        src = self.ocfg["rank_source_by_period"].get(period)
        if not src:
            raise SourceError(f"no known official source id for period_days={period}")
        filters = [
            {"field": "bigrank", "operator": "eq", "value": bigrank or self.cfg["bracket"]["official_bigrank"]},
            {"field": "match_type", "operator": "eq", "value": match_type},
        ]
        sorts = [{"data": {"field": "main_heroid", "order": "asc"}, "type": "sequence"}]
        time.sleep(self.ocfg["request_delay_s"])
        return self.query(src, filters, sorts)
