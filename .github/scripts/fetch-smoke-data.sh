#!/usr/bin/env bash
# Downloads the data the smoke tests read into a directory (default build/smoke-data):
#
#   cifp-2101.dat.gz        FAA CIFP 2101, ARINC 424-19 text      (public, from mitre-public/boogie LFS)
#   gibberish-sample.xml    randomized ARINC 424 XML, v23_4         (public, from mitre-public/boogie LFS)
#   boogie-test/            Lido 424-22 and US extracts, DAFIF 2601 (private, mitre-tdp/boogie-test)
#
# Public files are pinned to a boogie commit so results do not change underneath the tests. boogie-test is cloned only
# if it is not already present (CI checks it out with a deploy key) and only if this machine can read it over SSH; the
# smoke tests skip its checks otherwise, unless SMOKE_REQUIRE_PRIVATE=1.
set -euo pipefail

data="${1:-build/smoke-data}"
boogie_commit="5e6dc574ae770f35811b74d303174c27c5879f81"
boogie_test_commit="078c9eeb026fd099aa1034a24680a2776f67cdcb"
media="https://media.githubusercontent.com/media/mitre-public/boogie/${boogie_commit}"

mkdir -p "$data"

fetch() {
  local url="$1" file="$2"
  if [[ ! -s "$data/$file" ]]; then
    echo "Downloading $file"
    curl --fail --location --silent --show-error --retry 3 --output "$data/$file.part" "$url"
    mv "$data/$file.part" "$data/$file"
  fi
}

fetch "$media/boogie-arinc/src/test/resources/cifp-2101.dat.gz" cifp-2101.dat.gz
fetch "$media/boogie-xml/src/test/resources/v23_4/gibberish-sample.xml" gibberish-sample.xml

if [[ -d "$data/boogie-test" ]]; then
  echo "Using existing $data/boogie-test"
elif git ls-remote git@github.com:mitre-tdp/boogie-test.git HEAD >/dev/null 2>&1; then
  echo "Cloning mitre-tdp/boogie-test at ${boogie_test_commit}"
  git clone --quiet git@github.com:mitre-tdp/boogie-test.git "$data/boogie-test"
  git -C "$data/boogie-test" -c advice.detachedHead=false checkout --quiet "$boogie_test_commit"
  git -C "$data/boogie-test" lfs pull
else
  echo "Cannot read mitre-tdp/boogie-test over SSH; its smoke tests will be skipped."
fi
