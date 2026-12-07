"""Verified expectations for Airdrop Formatters.kt (run with python3).

Mirrors the exact semantics of the Kotlin code:
- formatFlop: BigDecimal(value.trim()) -> stripTrailingZeros().toPlainString()
  -> optional '-', group the integer part in chunks of 3 with ',',
  keep the fraction as-is (no trailing zeros left after stripTrailingZeros).
- formatCountdown(ms): d/h/m/s bucketing exactly as in Formatters.kt.
- snapshotTargetEpochMs = Instant.parse("2027-02-28T00:00:00Z").toEpochMilli().
- planck -> FLOP: 1 FLOP = 10^18 planck (18 decimals), converted with Decimal
  (exact, no float) to the decimal string the Rust core sends over the bridge.
"""
from decimal import Decimal, getcontext
from datetime import datetime, timezone

getcontext().prec = 60


def strip_trailing_zeros(plain: str) -> str:
    """BigDecimal.stripTrailingZeros().toPlainString() for a plain decimal string."""
    if "." not in plain:
        return plain
    int_part, frac = plain.split(".", 1)
    frac = frac.rstrip("0")
    return f"{int_part}.{frac}" if frac else int_part


def format_flop(value: str) -> str:
    v = value.strip()
    try:
        d = Decimal(v)
    except Exception:
        d = Decimal(0)
    plain = strip_trailing_zeros(format(d, "f"))
    sign = ""
    if plain.startswith("-"):
        sign = "-"
        plain = plain[1:]
    int_part, _, frac = plain.partition(".")
    grouped = ",".join(int_part[i:i + 3] for i in range(0, len(int_part), 3)[::-1])
    # rebuild chunks right-to-left like reversed().chunked(3)
    chunks = []
    i = len(int_part)
    while i > 0:
        chunks.append(int_part[max(0, i - 3):i])
        i -= 3
    grouped = ",".join(reversed(chunks))
    return f"{sign}{grouped}.{frac}" if frac else sign + grouped


def format_countdown(ms: int) -> str:
    if ms <= 0:
        return "0s"
    total = ms // 1000
    days = total // 86400
    hours = (total % 86400) // 3600
    minutes = (total % 3600) // 60
    seconds = total % 60
    if days > 0:
        return f"{days}d {hours}h"
    if hours > 0:
        return f"{hours}h {minutes}m"
    if minutes > 0:
        return f"{minutes}m {seconds}s"
    return f"{seconds}s"


def planck_to_flop(planck: int) -> str:
    """Exact planck -> FLOP decimal string (18 decimals)."""
    return format(Decimal(planck) / Decimal(10) ** 18, "f")


print("=== formatFlop(value: String) ===")
flop_cases = [
    "1234.500",           # doc example
    "0",
    "",
    "   ",
    "not-a-number",
    "1e18-is-not-sent",   # malformed on purpose
    " 1234.50 ",          # trimmed
    "1000",
    "1234567.890000",
    "-9876543.21",
    "0.500",
    "12.345678901234567890",   # 18-decimal planck-derived amount
    "1234567890123456782",     # raw integer planck-looking string
    "1500000000000000000",
    "980903",                  # headBlock-style integer
]
for c in flop_cases:
    print(f"formatFlop({c!r:>24}) = {format_flop(c)!r}")

print()
print("=== planck -> FLOP conversion (1 FLOP = 10^18 planck) ===")
planck_cases = [
    10**18,                      # exactly 1 FLOP
    5 * 10**17,                  # 0.5 FLOP (minimum refill spend)
    10 * 10**18,                 # 10 FLOP (grant / 24h cap)
    1234567890123456782,         # 18-digit odd planck amount
    15 * 10**17,                 # 1.5 FLOP
    2500000000000000000,         # 2.5 FLOP
]
for p in planck_cases:
    flop = planck_to_flop(p)
    print(f"{p:>22} planck = {flop:<24} FLOP  -> formatFlop = {format_flop(flop)!r}")

print()
print("=== formatCountdown(ms: Long) ===")
countdown_cases = [
    0, -5000,                       # never negative output
    30_000,                         # 30s
    330_000,                        # 5m 30s
    22_320_000,                     # 6h 12m (doc example)
    7_099_200_000,                  # 82d 4h (doc example, ~83d to snapshot)
    86_400_000,                     # exactly 1 day -> "1d 0h"
    1_200_000,                      # 20m 0s
    59_999,                         # 59s (floor of 59.999s)
]
for ms in countdown_cases:
    print(f"formatCountdown({ms:>13}) = {format_countdown(ms)!r}")

print()
print("=== snapshotTargetEpochMs ===")
target = int(datetime(2027, 2, 28, 0, 0, 0, tzinfo=timezone.utc).timestamp() * 1000)
print("Instant.parse('2027-02-28T00:00:00Z').toEpochMilli() =", target)

print()
print("=== daysUntil(epochMs) at a fixed 'now' ===")
now = int(datetime(2026, 12, 7, 6, 30, 0, tzinfo=timezone.utc).timestamp() * 1000)
for delta_days in (-1, 0, 0.5, 1, 5.5, 30, 82.9):
    epoch = now + int(delta_days * 86_400_000)
    days = max(0, (epoch - now) // 86_400_000)
    print(f"now+{delta_days:>6}d -> daysUntil = {days}")

print()
print("=== real remaining time from 2026-12-07 to the snapshot target ===")
print("whole days =", (target - now) // 86_400_000)
