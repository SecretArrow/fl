#!/usr/bin/env python3
"""Validate docs/content/*.json against the app's parser wire formats.

Wire formats (verified against the Kotlin sources):
- tasks.json       -> AirdropRepositoryImpl.TaskFile (id, category, title, description,
                      detail?, links[{label,url}], difficulty) + top-level (updatedAt?, tasks)
- guide.json       -> Models.kt GuideContent (updatedAt, sections[id,title,intro,
                      steps[title,body,links],links]) -- parsed by GuideViewModel/AiContext
- stats_fallback.json -> StatsRepositoryImpl.FallbackStatsDto (headBlock?, readyMiners?, wallets?)
                      + ignored informational keys (bundledAt, note)
"""
import json
import re
import sys

DOCS = "/home/z/my-project/docs/content"
ALLOWED_URLS = {
    "https://faucet.flop.network",
    "https://testnet.flopscan.io",
    "https://flopmesh.com",
    "https://gpus.flop.finance",
}
CATEGORIES = {"Setup", "Daily", "Advanced", "Safety"}
DIFFICULTIES = {"Easy", "Medium", "Hard"}
PLACEHOLDER_RE = re.compile(r"(TODO|lorem|ipsum|XXX|____|【|】|\[\.\.\.\])")

errors = []


def check(cond, msg):
    if not cond:
        errors.append(msg)


def words(text):
    return len(text.split())


# ---------------------------------------------------------------- tasks.json
with open(f"{DOCS}/tasks.json", encoding="utf-8") as f:
    tasks_file = json.load(f)

check(set(tasks_file) == {"updatedAt", "tasks"}, f"tasks.json top-level keys: {set(tasks_file)}")
tasks = tasks_file["tasks"]
print(f"tasks.json: updatedAt={tasks_file['updatedAt']}, {len(tasks)} tasks")
cat_counts, diff_counts, ids = {}, {}, []
for t in tasks:
    expected = {"id", "category", "title", "description", "detail", "links", "difficulty"}
    check(set(t) == expected, f"task {t.get('id')}: keys {set(t)} != {expected}")
    check(t["category"] in CATEGORIES, f"task {t['id']}: bad category {t['category']}")
    check(t["difficulty"] in DIFFICULTIES, f"task {t['id']}: bad difficulty {t['difficulty']}")
    check(isinstance(t["title"], str) and t["title"].strip(), f"task {t['id']}: empty title")
    check(isinstance(t["description"], str) and t["description"].strip(), f"task {t['id']}: empty description")
    check(t["detail"] is None or isinstance(t["detail"], str), f"task {t['id']}: detail not str|null")
    for ln in t["links"]:
        check(set(ln) == {"label", "url"}, f"task {t['id']}: link keys {set(ln)}")
        check(ln["url"] in ALLOWED_URLS, f"task {t['id']}: unapproved url {ln['url']}")
        check(ln["label"].strip() != "", f"task {t['id']}: blank link label")
    check(not PLACEHOLDER_RE.search(json.dumps(t, ensure_ascii=False)), f"task {t['id']}: placeholder text")
    ids.append(t["id"])
    cat_counts[t["category"]] = cat_counts.get(t["category"], 0) + 1
    diff_counts[t["difficulty"]] = diff_counts.get(t["difficulty"], 0) + 1
    print(f"  [{t['category']:<7}] [{t['difficulty']:<6}] {t['id']}: {t['title']}")
check(len(ids) == len(set(ids)), "duplicate task ids")
print(f"  categories: {cat_counts}  difficulties: {diff_counts}  total: {len(tasks)}")

# ---------------------------------------------------------------- guide.json
with open(f"{DOCS}/guide.json", encoding="utf-8") as f:
    guide = json.load(f)

check(set(guide) == {"updatedAt", "sections"}, f"guide.json top-level keys: {set(guide)}")
print(f"\nguide.json: updatedAt={guide['updatedAt']}, {len(guide['sections'])} sections")
section_ids = []
required_topics = ["FLOP Network", "airdrop genesis", "langkah demi langkah", "anti-sybil", "snapshot", "seed phrase"]
for s in guide["sections"]:
    check(set(s) == {"id", "title", "intro", "steps", "links"}, f"section {s.get('id')}: keys {set(s)}")
    for st in s["steps"]:
        check(set(st) == {"title", "body", "links"}, f"section {s['id']}: step keys {set(st)}")
        for ln in st.get("links", []):
            check(set(ln) == {"label", "url"}, f"section {s['id']}: step link keys {set(ln)}")
            check(ln["url"] in ALLOWED_URLS, f"section {s['id']}: unapproved url {ln['url']}")
    for ln in s["links"]:
        check(set(ln) == {"label", "url"}, f"section {s['id']}: link keys {set(ln)}")
        check(ln["url"] in ALLOWED_URLS, f"section {s['id']}: unapproved url {ln['url']}")
    check(not PLACEHOLDER_RE.search(json.dumps(s, ensure_ascii=False)), f"section {s['id']}: placeholder text")
    wcount = words(s["intro"]) + sum(words(st["title"]) + words(st["body"]) for st in s["steps"])
    section_ids.append(s["id"])
    print(f"  {s['id']} ({len(s['steps'])} steps, ~{wcount} kata): {s['title']}")
check(len(section_ids) == len(set(section_ids)), "duplicate section ids")
joined = " ".join(s["title"] + " " + s["intro"] for s in guide["sections"])
for topic in required_topics:
    check(topic.lower() in joined.lower(), f"guide.json missing required topic: {topic}")
# AiContext uses only the FIRST line of each intro -> each intro must be one
# self-contained line (no \n) that summarizes the section.
for s in guide["sections"]:
    check("\n" not in s["intro"], f"section {s['id']}: intro must be a single line (AiContext firstLine)")

# ------------------------------------------------------- stats_fallback.json
with open(f"{DOCS}/stats_fallback.json", encoding="utf-8") as f:
    stats = json.load(f)

parsed_keys = {"headBlock", "readyMiners", "wallets"}
check(parsed_keys <= set(stats), f"stats_fallback.json missing parsed keys: {parsed_keys - set(stats)}")
check(set(stats) == {"bundledAt", "note", "headBlock", "readyMiners", "wallets"},
      f"stats_fallback.json key set differs from stub: {set(stats)}")
head, miners, wallets = stats["headBlock"], stats["readyMiners"], stats["wallets"]
check(isinstance(head, int) and not isinstance(head, bool) and 0 < head <= 2**63 - 1, "headBlock not a valid Long")
check(isinstance(miners, int) and not isinstance(miners, bool) and 0 < miners <= 2**31 - 1, "readyMiners not a valid Int")
check(isinstance(wallets, int) and not isinstance(wallets, bool) and 0 < wallets <= 2**63 - 1, "wallets not a valid Long")
check(miners < wallets, "readyMiners should be far smaller than wallets on a testnet")
# Consistency vs the repo's own fixtures captured 2026-12-07:
#   flopmesh /live head = 982870 at 2026-12-07T04:20:31Z (core/src/stats.rs fixture)
#   faucet /limits asOf = 2026-12-07T04:19:22Z (core/src/faucet.rs fixture)
# The bundled snapshot must not be newer than those live captures and should be
# close to them (same day). 1967 blocks behind ~= a few hours at typical
# Substrate block times (2-12s).
LIVE_HEAD_2026_12_07 = 982870
check(head < LIVE_HEAD_2026_12_07, "bundled headBlock must be <= the live head captured on 2026-12-07")
for bt in (2, 6, 12):
    hours = (LIVE_HEAD_2026_12_07 - head) * bt / 3600
    print(f"  head {head} -> {LIVE_HEAD_2026_12_07 - head} blocks behind live 2026-12-07 capture "
          f"(~{hours:.1f} h at {bt}s block time)")
check((LIVE_HEAD_2026_12_07 - head) < 50_000, "bundled headBlock implausibly far behind same-day capture")
print(f"stats_fallback.json: bundledAt={stats['bundledAt']}, headBlock={head}, "
      f"readyMiners={miners}, wallets={wallets}")
print(f"  ratio wallets/readyMiners = {wallets / miners:.1f}")

# ---------------------------------------------------------------- verdict
if errors:
    print("\nFAILED:")
    for e in errors:
        print(f"  - {e}")
    sys.exit(1)
print("\nALL CHECKS PASSED")
