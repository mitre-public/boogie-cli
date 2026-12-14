#!/usr/bin/env bash
# Smoke tests: runs the installed boogie command against real data and checks exit codes and known output lines.
#
#   .github/scripts/smoke.sh BOOGIE DATA
#
# BOOGIE is the launcher, e.g. build/install/boogie/bin/boogie, so the distribution users install is what is tested.
# DATA is a directory filled by fetch-smoke-data.sh. Checks for missing files are skipped, unless
# SMOKE_REQUIRE_PRIVATE=1 makes a missing boogie-test checkout a failure, as in CI.
#
# Expected lines come from fixed data cycles, so they change only when the data or the output format does. The same
# fixes (GOSHI, the IBOS localizer) appear in several sources, which checks that every format resolves them alike.
set -uo pipefail

boogie="${1:?usage: smoke.sh BOOGIE DATA}"
data="${2:?usage: smoke.sh BOOGIE DATA}"
private="$data/boogie-test"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

failures=0
checks=0
name=""
status=0

pass() { checks=$((checks + 1)); }
fail() {
  checks=$((checks + 1))
  failures=$((failures + 1))
  echo "  FAIL: $*"
}

# Runs boogie with the given arguments, keeping its output, diagnostics and exit status for the checks that follow.
run() {
  name="$*"
  local start=$SECONDS
  "$boogie" "$@" >"$work/out" 2>"$work/err"
  status=$?
  echo "boogie $name  ($((SECONDS - start))s, exit $status)"
}

# Runs boogie on standard input from a file, as in `boogie -f - ... < FILE`, so fixes are found in a single pass.
run_stdin() {
  local file="$1"
  shift
  name="-f - $* < $file"
  local start=$SECONDS
  "$boogie" -f - "$@" <"$file" >"$work/out" 2>"$work/err"
  status=$?
  echo "boogie $name  ($((SECONDS - start))s, exit $status)"
}

# Checks the exit status, 0 unless given.
exits() {
  local expected="${1:-0}"
  if [[ "$status" -eq "$expected" ]]; then pass; else fail "exit $status, expected $expected; stderr: $(head -3 "$work/err")"; fi
}

# Checks that standard output contains each fixed string.
prints() {
  local text
  for text in "$@"; do
    if grep -qF -- "$text" "$work/out"; then pass; else fail "output lacks: $text"; fi
  done
}

# Checks that standard output has a line matching an extended regular expression.
matches() {
  if grep -qE -- "$1" "$work/out"; then pass; else fail "no output line matches: $1"; fi
}

# Checks that nothing was written to standard error, e.g. no skipped malformed lines.
quiet() {
  if [[ ! -s "$work/err" ]]; then pass; else fail "stderr: $(head -3 "$work/err")"; fi
}

# Returns success if a data file exists; otherwise reports the section as skipped, or failed under SMOKE_REQUIRE_PRIVATE.
has() {
  if [[ -e "$1" ]]; then
    return 0
  fi
  if [[ "${SMOKE_REQUIRE_PRIVATE:-0}" == "1" && "$1" == "$private"* ]]; then
    fail "missing $1"
  else
    echo "SKIP: missing $1"
  fi
  return 1
}

section() { echo; echo "== $*"; }

section "FAA CIFP 2101, ARINC 424-19 text"
if has "$data/cifp-2101.dat.gz"; then
  run -f "$data/cifp-2101.dat.gz" -s 19 -c Airport -i KBOS
  exits; quiet
  prints "KBOS — GENERAL EDWARD LAWRENCE LOGAN" "Approaches (17):"

  run -f "$data/cifp-2101.dat.gz" -s 19 -c Approach -i KBOS/I04R
  exits; quiet
  prints "010 IF GOSHI  42.036414, -71.163094" \
    "nav IBOS 214.7°/16.9 NM @ 42.382214, -70.996719" \
    "030 CF RW04R  42.354042, -71.010353"

  # CIFP is sorted by customer area, so these Canadian procedures precede the US enroute waypoints they use.
  run -f "$data/cifp-2101.dat.gz" -s 19 -c Procedure -n 1
  exits
  prints "CYQG BARII2 — SID" "010 IF HUUTZ  41.705178, -83.589931"

  run_stdin "$data/cifp-2101.dat.gz" -s 19 -c Procedure -n 1
  exits
  prints "CYQG BARII2 — SID" "010 IF HUUTZ  41.705178, -83.589931"

  run -f "$data/cifp-2101.dat.gz" -s 19 -c ControlledAirspace -i KBOS
  exits; quiet
  prints "KBOS (C) — BOSTON AREA C" "Center: KBOS @ 42.362944, -71.006389" \
    "0060 RE clockwise arc  42.689750, -70.950111 → 42.142750, -71.332722  center 42.357444, -70.989556  radius 20 NM"
  cp "$work/out" "$work/expected"

  # Airspaces sort after the airports that are their centers; from standard input each is held until its center is read.
  run_stdin "$data/cifp-2101.dat.gz" -s 19 -c ControlledAirspace -i KBOS
  exits
  if cmp -s "$work/out" "$work/expected"; then pass; else fail "standard input output differs from file output"; fi

  run -f "$data/cifp-2101.dat.gz" -s 19 -c RestrictiveAirspace -i R2508
  exits; quiet
  prints "2508 (A) — R-2508" "Segments (18):" "0180 GE great circle  37.200000, -118.584167 → 37.200000, -117.334167"

  # Output is UTF-8 whatever the locale, so the heading's dash is not written as "?".
  LC_ALL=C LANG=C run -f "$data/cifp-2101.dat.gz" -s 19 -c Airport -i KBOS
  exits
  prints "KBOS — GENERAL EDWARD LAWRENCE LOGAN" "Magnetic variation: 15° W"

  run -f "$data/cifp-2101.dat.gz" -s 19 -c Bogus
  exits 2
fi

section "Randomized ARINC 424 XML (v23_4)"
if has "$data/gibberish-sample.xml"; then
  run -f "$data/gibberish-sample.xml" -c Airport -n 1
  exits
  prints "Coordinates:"

  run -f "$data/gibberish-sample.xml" -c Approach -n 5
  exits
  matches 'nav .* @ -?[0-9]+\.[0-9]{6}, -?[0-9]+\.[0-9]{6}$'
  cp "$work/out" "$work/expected"

  run_stdin "$data/gibberish-sample.xml" -c Approach -n 5
  exits
  if cmp -s "$work/out" "$work/expected"; then pass; else fail "standard input output differs from file output"; fi

  run -f "$data/gibberish-sample.xml" -c ControlledAirspace -n 5
  exits
  matches '^  Center: .* @ -?[0-9]+\.[0-9]{6}, -?[0-9]+\.[0-9]{6}$'
  cp "$work/out" "$work/expected"

  run_stdin "$data/gibberish-sample.xml" -c ControlledAirspace -n 5
  exits
  if cmp -s "$work/out" "$work/expected"; then pass; else fail "standard input output differs from file output"; fi

  run -f "$data/gibberish-sample.xml" -c FirUir -n 1
  exits
  prints "Segments ("
fi

section "Lido ARINC 424-22 world file"
if has "$private/A424-22std.dat.gz"; then
  run -f "$private/A424-22std.dat.gz" -c Approach -i KBOS/I04R
  exits; quiet
  prints "010 IF GOSHI  42.036414, -71.163094" "nav IBOS 214.7°/16.9 NM @ 42.382214, -70.996719"

  # One of the few airway legs with a recommended navaid; airway navaids have no section, so this uses the
  # identifier-and-region lookup.
  run -f "$private/A424-22std.dat.gz" -c Airway -i J583
  exits; quiet
  prints "0010 SHAIK CY  51.557939, -66.546803" "nav YWK @ 52.960106, -66.853889"

  run -f "$private/A424-22std.dat.gz" -c Airway -i J75
  exits
  prints "0010 LAGAM VE  22.255556, 84.816667"

  # A GLS approach, whose recommended navaid is a GLS station (PT).
  run -f "$private/A424-22std.dat.gz" -c Approach -i UEEE/J05
  exits; quiet
  prints "nav G05A 231.4°/12 NM @ 62.087972, 129.750667"

  # A departure from a helipad (PH) fix.
  run -f "$private/A424-22std.dat.gz" -c Sid -i CYCX/EMLOB1
  exits; quiet
  prints "010 FA H1     45.837772, -66.436706"
fi

section "Lido US extract, 2312"
if has "$private/LidoMIT-2312-US.gz"; then
  run -f "$private/LidoMIT-2312-US.gz" -c Approach -i KBOS/I04R
  exits; quiet
  prints "010 IF GOSHI  42.036414, -71.163094" "nav IBOS 213.9°/16.9 NM @ 42.382214, -70.996719"

  run -f "$private/LidoMIT-2312-US.gz" -c Airport -i KBOS
  exits
  prints "KBOS — "

  run -f "$private/LidoMIT-2312-US.gz" -c FirUir -i KZBW
  exits; quiet
  prints "KZBW — BOSTON ARTCC" "Type: F (FIR)"
fi

section "DAFIF 8.1 cycle 2601, zip"
if has "$private/DAFIF8_1_2601.zip"; then
  run -f "$private/DAFIF8_1_2601.zip" -c Airport -i KBOS
  exits; quiet
  prints "KBOS — GENERAL EDWARD LAWRENCE LOGAN INTL" "Runways: 04L/22R, 04R/22L, 09/27, 14/32, 15L/33R, 15R/33L" \
    "Approaches (19):"

  run -f "$private/DAFIF8_1_2601.zip" -c Approach -i KBOS/I04R
  exits; quiet
  prints "010 IF GOSHI  42.036414, -71.163094" "nav IBOS 214.7°/16.9 NM @ 42.382214, -70.996719"

  run -f "$private/DAFIF8_1_2601.zip" -c Airway -i J75
  exits
  prints "LAGAM  22.255556, 84.816667    → MALSU  20.853689, 85.481233"

  run -f "$private/DAFIF8_1_2601.zip" -c Boundary -i CZ00460
  exits
  prints "CZ00460 — HOULTON INTL, ME CTLZ" "0010 C circle  center 46.123056, -67.791944  radius 6.5 NM"

  run -f "$private/DAFIF8_1_2601.zip" -c Suas -i USP201
  exits
  prints "Type: prohibited"
fi

section "DAFIF 8.1 subset, flat folder of .TXT files"
if has "$private/ARPT.TXT"; then
  run -f "$private" -c Airport -i TNCA
  exits; quiet
  prints "TNCA — REINA BEATRIX INTL" "Approaches (6): G11, G29, I11-Y, I11-Z, S11, S29"

  run -f "$private" -c Approach -i TNCA/G11
  exits
  prints "010 IF ELUMO  12.452311, -70.243250"
fi

echo
if [[ "$checks" -eq 0 ]]; then
  echo "No smoke test data found in $data; run .github/scripts/fetch-smoke-data.sh first."
  exit 1
fi
echo "$((checks - failures))/$checks checks passed."
[[ "$failures" -eq 0 ]]
