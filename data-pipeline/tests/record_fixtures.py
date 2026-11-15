"""Re-record test fixtures from the live sources (run by hand only when sources change).

    python tests/record_fixtures.py
"""
import json
import re
from pathlib import Path

from mlbb_pipeline.config import load_config
from mlbb_pipeline.sources.mlbbhub import HubClient
from mlbb_pipeline.sources.official import OfficialClient

FIX = Path(__file__).parent / "fixtures"
KEEP = 12  # heroes per fixture, keeps files small


def main():
    cfg = load_config()
    with OfficialClient(cfg) as c:
        heroes, mt0, mt1 = c.heroes(), c.rank_records(0), c.rank_records(1)
    for name, recs in (("official_heroes.json", heroes), ("official_mt0.json", mt0), ("official_mt1.json", mt1)):
        (FIX / name).write_text(json.dumps(recs[:KEEP], ensure_ascii=False, indent=1), encoding="utf-8")
    with HubClient(cfg) as hub:
        stats = hub.stats()
        stats["heroes"] = stats["heroes"][:KEEP]
        (FIX / "hub_stats.json").write_text(json.dumps(stats, indent=1), encoding="utf-8")
        html = hub._get("/heroes/masha").text
    # keep only the flight chunk(s) holding the builds, wrapped in a tiny page
    chunks = re.findall(r'<script>self\.__next_f\.push\(\[1,"(?:[^"\\]|\\.)*"\]\)</script>', html)
    keep = [ch for ch in chunks if "builds" in ch and "slot" in ch]
    (FIX / "hub_hero_masha.html").write_text("<html><body>" + "".join(keep) + "</body></html>", encoding="utf-8")
    print("fixtures written:", sorted(p.name for p in FIX.iterdir()))


if __name__ == "__main__":
    main()
