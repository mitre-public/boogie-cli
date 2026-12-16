# Boogie CLI

`boogie` is a command-line viewer built on [Boogie](https://github.com/mitre-public/boogie)'s
`boogie-arinc` and `boogie-dafif` record specs. Print compact views of ARINC 424 records from either ARINC 424 XML
or legacy fixed-width (132-column) text, or of DAFIF 8.1 records from a DAFIF zip or extracted folder:

```shell
boogie -f file.xml -c Airport -i KBOS
boogie -f cifp-2101.dat -s 19 -c Airport -i KBOS
boogie -f DAFIF8_1_2601.zip -c Airport -i KBOS
```

Fixed-width text is parsed as ARINC 424 Supplement 22 unless `-s` says otherwise. **The FAA CIFP is
Supplement 19, so always read it with `-s 19`**; see [Reading behavior](#reading-behavior).

```text
KBOS — GENERAL EDWARD LAWRENCE LOGAN
  Coordinates: 42.362944, -71.006389 | Elevation: 19 ft
  ICAO region: K6 | IATA: BOS | Magnetic variation: 15° W | Longest runway: 10000 ft | Transition altitude: 18000 ft
  Runways: RW04L, RW04R, RW09, RW14, RW15L, RW15R, RW22L, RW22R, RW27, RW32, RW33L, RW33R
  SIDs (9): BLZZR4, BRUWN5, CELTK5, HYLND5, LBSTA6, PATSS5, REVSS4, SSOXS5, WYLYY3
  STARs (6): GDM4, JFUND2, OOSHN5, ORW7, ROBUC3, WOONS2
  Approaches (17): I04R, I15R, I22L, I27, I33L, L04R, L15R, L22L, L27, L33L, R04R, R15R, R22L, R27, R32, R33L, VDM-A
```

Procedures and airways show one line per leg, with the coordinates of the leg's fix and, after `nav`, its
recommended navaid with the bearing (theta) and distance (rho) from the navaid to the fix and the navaid's
coordinates:

```text
$ boogie -f cifp-2101.dat -s 19 -c Approach -i KBOS/I04R
KBOS I04R — Approach (8 legs)
  Transition GOSHI (route type A)
    010 IF GOSHI  42.036414, -71.163094    alt @6000  spd -210 kt
    020 TF WINNI  42.117142, -71.124506    alt +4000
  Common route (route type I) | MSA center: BOS
    010 IF WINNI  42.117142, -71.124506    alt J4000/1700  nav IBOS 214.7°/16.9 NM @ 42.382214, -70.996719
    011 CF NABBO  42.195189, -71.087000    crs 35°  dist 5 NM  alt +3000  nav IBOS 214.7°/11.9 NM @ 42.382214, -70.996719
    ...
```

Each transition's header shows the centers of the minimum sector altitudes (MSAs) its legs refer to; a
transition can refer to several, and text input adds each one's multiple code, e.g. `LGA (B)`. Only RF legs
show a `center`, the center of their arc.

Transitions coded for particular aircraft show them, e.g. `Aircraft: F (categories A, B)` from column 26 of
ARINC 424-20 and later text, or `Aircraft: categories A, B; jets` from XML. A transition coded once for each
category or type is shown once for each coding.

From ARINC 424 XML, a transition with a terminal arrival area (TAA) shows it before its legs: its position
(straight-in or center fix, left base or right base), IAF, then each sector's bearings, distances, minimum
altitude, and `PT` or `NoPT`:

```text
  Transition ALPHA | Aircraft: categories A, B; jets
    TAA left base | IAF: ALPHA | Bearings from: BRAVO
      120°–300°  0–30 NM  alt 4000 ft  NoPT
      300°–120°  30 NM  alt 6000 ft  PT
    010 IF ALPHA
```

Coordinates are latitude, longitude in decimal degrees, rounded to six decimal places.
Missing values appear as `-`.

### Fix and navaid coordinates

Legs name their fix and recommended navaid rather than carrying their positions, so the coordinates come
from those records in the same input:

- **ARINC 424 text:** a leg names its fix by identifier, ICAO region, and section and subsection (e.g.
  `GOSHI K6 PC`, a KBOS terminal waypoint), and a procedure leg names its recommended navaid the same way
  (e.g. `IBOS K6 PI`, a localizer). These are matched against waypoint, VHF navaid, NDB, localizer, GLS,
  runway, helipad (from V21), airport and heliport records. Anything not found that way, including an airway leg's navaid, which has
  no section, is matched by identifier and region alone when that is unambiguous.
- **ARINC 424 XML:** a leg's `fixRef` and `recNavaidRef` are matched to the `referenceId` of the elements
  that define them, using each element's `location`.
- **DAFIF:** `TRM_SEG` lines carry their waypoint's and navaids' coordinates, and `ATS` lines their
  waypoints', so nothing is looked up. DAFIF airways have no recommended navaids.

A leg whose fix has no known coordinates (or no fix, such as a `VA` leg) leaves the fix column blank, and
the column is omitted when no leg of a procedure or airway has coordinates. A navaid without known
coordinates is shown without the `@` part.

## Install

With [Homebrew](https://brew.sh), from the [mitre-public/aviation](https://github.com/mitre-public/homebrew-aviation)
tap:

```shell
brew install mitre-public/aviation/boogie
```

It runs on Homebrew's `openjdk`; set `JAVA_HOME` to use another Java 17 or later. Otherwise download
`boogie-VERSION.tar.gz` or `.zip` from [Releases](https://github.com/mitre-public/boogie-cli/releases), extract it, and
run `bin/boogie` with Java 17 or later, or build it as below.

## Build and run

Java 17 or later is required to build and run. From the repository root:

```shell
./gradlew install          # installs ~/.local/bin/boogie
boogie --help
```

`install` copies the application to `<prefix>/libexec/boogie` and links `<prefix>/bin/boogie` to its
launcher, the layout Homebrew uses for Java tools. Choose the prefix with `-Pprefix=...` (default `~/.local`),
and remove it again with `./gradlew uninstall` (with the same `-Pprefix`).

To run from the build directory instead:

```shell
./gradlew installDist
export PATH="$PWD/build/install/boogie/bin:$PATH"
```

To install elsewhere by hand, copy the entire `build/install/boogie` directory;
the launcher needs the adjacent `lib` directory. Create distributable archives with
`./gradlew distZip distTar`.

## Versioning

Releases are numbered after the Boogie version they are built against: `boogie` in
`gradle/libs.versions.toml` (which sets both `boogie-arinc` and `boogie-dafif`, released together),
then a release number. With Boogie 8.1.1 the releases are `8.1.1-1`, `8.1.1-2`, …; after an update to
Boogie 8.2.0 they start again at `8.2.0-1`. Each release is tagged with its version, as Boogie's are.

To release, run **Actions → release → Run workflow** on `main`. It picks the next number from the
existing tags for the current Boogie version, tests, builds `boogie-VERSION.tar.gz` and `.zip` with
SHA-256 checksums, checks that the packaged command prints that version, and creates the GitHub release
and tag. The tap's daily `brew bump` workflow then opens a pull request updating the Homebrew
formula to the new release. Nothing in the repository records the number, so a Boogie update needs only the
`libs.versions.toml` change. Builds outside the workflow are versioned with the Boogie version alone,
e.g. `8.1.1`; pass `-PcliRelease=N` to build a numbered release by hand.

## Options

| Option | Meaning |
| --- | --- |
| `-f`, `--file` | Required input file, or a DAFIF zip or folder (see [DAFIF](#dafif)); use `-` for standard input. XML or text is detected from the content, and gzip input is decompressed. |
| `-c`, `--class` | Required record class, case-insensitive. `-r`/`--record` is accepted as an alias. |
| `-i`, `--id` | Exact, case-insensitive identifier match (see below). |
| `-s`, `--supplement` | ARINC 424 supplement used to parse text: `18`–`22` (or `V18`–`V22`), or the `_NAV`/`_AIRSPACE` variants such as `V22_NAV`. Defaults to `V22`. Use `19` for the FAA CIFP; see [Reading behavior](#reading-behavior). Ignored for XML and DAFIF. |
| `-n`, `--limit` | Positive maximum number of matches to print. |
| `--list-records` | List the XML classes, the text classes for the `-s` supplement, and the DAFIF classes. |
| `-v`, `--version` | Show the CLI version and the Boogie version it was built with, e.g. `boogie 8.1.0-1 (Boogie 8.1.0)`. Boogie releases `boogie-arinc` and `boogie-dafif` together, so they share that version. |
| `-h`, `--help` | Show usage. |

```shell
boogie -f cifp.dat -s 19 -c Runway -i KBOS          # all KBOS runways
boogie -f cifp.dat -s 19 -c Runway -i KBOS/RW04R    # one runway
boogie -f cifp.dat -s 19 -c Sid -i KBOS             # every KBOS SID, leg by leg
boogie -f lido.dat.gz -c Airway -i J75
boogie -f lido.dat.gz -c Airport -i LHR             # IATA codes work for airports
boogie -f lido.dat.gz -c FirUir -n 3 | less
```

## Classes

Both formats have tailored views for `Airport`, `Runway`, `Waypoint`, `Heliport`, `Ndb`,
`VhfNavaid`, `Airway`, `Sid`, `Star`, `Approach`, `Procedure` (all three),
`HoldingPattern` (text only), and the airspaces `ControlledAirspace`, `RestrictiveAirspace` and `FirUir`
(see [Airspaces](#airspaces)). The views print the same record the same way in either format, so
XML and text from the same cycle can be compared line by line. Remaining differences come from
the data: XML splits an approach's final and missed segments, puts the glide slope intercept on
the final approach rather than in a `J` altitude descriptor, and keeps a collocated VOR and DME
as separate `vhfNavaid` records, distinguished by `Type`.

In XML, `Waypoint` covers `waypoint` and `terminalWaypoint`, `Ndb` covers `ndb` and
`terminalNdb`, and `Localizer`/`Ils` selects `localizerGlideslope`. Any other element name gets
a generic summary of its direct fields.

In text, every other record type in the chosen version is available by its Boogie spec name,
e.g. `LocalizerGlideSlope` (or `Localizer`/`Ils`), `GnssLandingSystem` (`Gls`), `Helipad`,
`AirportPrimaryExtension` and `Header01` (`Header`). These print every populated field; values the version's field spec cannot decode
are shown raw and marked `(unparsed)`.

`-i` matches a record's own identifier, its airport when it has one (in XML, the enclosing
`airport` or `heliport`), or `AIRPORT/IDENTIFIER`. Airports also match their IATA code. For
example, `-c Waypoint -i KBOS` lists KBOS terminal waypoints, and `-c Approach -i I04R` lists
I04R at every airport.

### Airspaces

`ControlledAirspace`, `RestrictiveAirspace` and `FirUir` show each airspace once, with its boundary one segment per
line. In ARINC 424 text an airspace is a run of records, one per segment. They are grouped while they are contiguous,
by the same fields Boogie's airspace assemblers use: center, type, classification and multiple code for controlled
airspaces; designation, type and multiple code for restrictive airspaces; and identifier, address and indicator for
FIRs and UIRs. In XML an airspace is one element with its segments.

```text
$ boogie -f cifp-2101.dat -s 19 -c ControlledAirspace -i KBOS -n 3
...
KBOS (C) — BOSTON AREA C
  Type: T (Class B) | Class: B | ICAO region: K6
  Center: KBOS @ 42.362944, -71.006389
  Altitude: 3000 ft MSL to 7000 ft MSL
  Segments (4):
    0030 G  great circle  42.142750, -71.332722 → 42.196556, -71.247139
    0040 R  clockwise arc  42.196556, -71.247139 → 42.606722, -70.960000  center 42.357444, -70.989556  radius 15 NM  bearing 230°
    0050 G  great circle  42.606722, -70.960000 → 42.689750, -70.950111
    0060 RE clockwise arc  42.689750, -70.950111 → 42.142750, -71.332722  center 42.357444, -70.989556  radius 20 NM  bearing 5°
```

- The heading is the center (controlled), designation (restrictive) or identifier (FIR/UIR), with the multiple code
  that tells apart several airspaces of one center or designation, e.g. `KBOS (C)`, and the airspace's name.
- `Type` shows the type as coded, followed by the name pilots and controllers use, since the codes rarely match
  it: ARINC 424 text codes (5.213, 5.128, 5.117) such as `T (Class B)`, `Z (Class D/CTR)`, `R (TRSA/radar area)`,
  `M (TMA)` or, for restrictive airspace, `M (MOA)`, and XML enumeration values such as `TerminalControl (TMA)` or
  `MilitaryOps (MOA)`. A value without a common name is shown alone.
- Each segment shows its sequence number, its boundary via code (ARINC 424 5.118) and the shape it names, and its
  ends: it runs from its own point to the next segment's, and a segment coded `E`, or the last, back to the first point
  of its description. An airspace with a hole or several parts has several descriptions. Arcs and circles add their
  center (arc origin), radius and the bearing from the center to the arc's start.
- Altitude limits are shown in feet with `MSL` or `AGL`, or as coded, e.g. `GND`, `FL180` or `UNLTD`. Text records
  often give names and limits on the first record only; a later record whose own limits differ shows them on its
  segment as `alt`. FIR/UIR segments show the adjacent FIR or UIR.
- A controlled airspace's center is looked up like a leg's fix, from the airport, heliport or other record its center
  names (text columns 10–16, or XML `controlledAirspaceCenterRef`). A center that is a FIR or UIR is marked
  `(FIR/UIR)` and has no single location, and a center given without a section is matched by identifier and region
  only.
- `-i` matches a controlled airspace's center, e.g. `-i KBOS` for every KBOS area, also in XML, where the center is a
  reference; a restrictive airspace's designation, also with its type when it begins with a digit (`2508`, `R2508`
  or `R-2508`); and a FIR or UIR's identifier.

## DAFIF

Pass a DAFIF 8.1 release as `-f`, either the zip as distributed (e.g. `DAFIF8_1_2601.zip`, read without
extracting it) or an extracted folder. A view reads only the files it needs and joins them, e.g. an airport
from `ARPT/ARPT.TXT` with its runways from `ARPT/RWY.TXT` and procedure names from `TRM/TRM_PAR.TXT`.

Files are found the same way in a zip or a folder, following the release layout:

- Current data is read from `DAFIFT/<GROUP>/<FILE>.TXT`, wherever the `DAFIFT` folder is: below `DAFIF8_1`, below
  a renamed top folder such as `DAFIF8_1_2601`, or at the top. So `-f` can name the zip, the `DAFIF8_1` folder,
  its `DAFIFT` folder or a folder containing either.
- Without a `DAFIFT` folder, files are found at `<GROUP>/<FILE>.TXT` or as `<FILE>.TXT` directly, e.g. a folder
  holding `ARPT.TXT`, `RWY.TXT` and `TRM_PAR.TXT`.
- Same-named files in the `T_TRANS` (changes since the last cycle) and heliport (`HLPT`, `TRMH`, `SUPPH`) folders
  are never read in place of current data.
- Names match without regard to case. Folders are searched six levels deep.

ZIP archives are read only as DAFIF releases, and only from a file, not from standard input.

```text
$ boogie -f DAFIF8_1_2601.zip -c Approach -i KBOS/I04R
KBOS I04R — Approach: ILS RW04R (8 legs)
  Transition GOSHI (type A, approach transition)
    010 IF GOSHI  42.036414, -71.163094    alt 6000
    020 TF WINNI  42.117142, -71.124506    alt +4000  nav IBOS 214.7°/16.9 NM @ 42.382214, -70.996719
  Common route (type I, ILS)
    010 IF WINNI  42.117142, -71.124506    alt J4000/1700  nav IBOS 214.7°/16.9 NM @ 42.382214, -70.996719
    020 CF NABBO  42.195189, -71.087000    crs 34.7°  dist 5 NM  alt +3000  nav IBOS 214.7°/11.9 NM @ 42.382214, -70.996719
    ...
```

| Class | Files | `-i` matches |
| --- | --- | --- |
| `Airport` | `ARPT`, `RWY`, `TRM_PAR` | ICAO code, DAFIF identifier (e.g. `US05375`) or FAA/host identifier (e.g. `BOS`) |
| `Runway` | `ARPT`, `RWY` | the airport, or `AIRPORT/04R`, `AIRPORT/RW04R` |
| `Ils` (`Localizer`) | `ARPT`, `ILS` | the airport, the component's identifier (e.g. `IBOS`), or `AIRPORT/04R` |
| `Navaid` | `NAV` | navaid identifier |
| `Waypoint` | `WPT` | waypoint identifier, its ICAO code (the airport, for terminal waypoints), or `ICAO/IDENTIFIER` |
| `Airway` | `ATS` | route identifier |
| `Sid`, `Star`, `Approach`, `Procedure` | `TRM_SEG` | procedure code (e.g. `I04R`), the airport, or `AIRPORT/CODE` |
| `Boundary` | `BDRY_PAR`, `BDRY` | boundary identifier or name |
| `Suas` | `SUAS_PAR`, `SUAS` | special use airspace identifier or name |

Any DAFIF file name, such as `TRM_PAR`, `ADD_RWY` or `ATS`, prints every populated field of each line and
matches its first field or ICAO code. DAFIF identifiers are not unique worldwide (several countries have a
`J75`), so qualify by airport where you can, or use `-n`.

Lines are split by the field order of `boogie-dafif`'s record specs without its per-field validation, so a
malformed value is shown as it is rather than hiding the record. Coded values such as navaid, boundary and
special use airspace types are shown with their meaning, frequencies in MHz or kHz, and magnetic variation in
decimal degrees. DAFIF's `U` (unknown) is shown as missing. Heliport files (`HLPT`, `TRMH`, `SUPPH`) and the
`T_TRANS` change files are not read.

DAFIF is distribution-restricted, so this repository's DAFIF tests build a small synthetic folder instead of
including DAFIF data.

## Reading behavior

Text is streamed and only primary records of the selected class are parsed, using the
`RecordSpec`s that `boogie-arinc` defines for the chosen supplement. The ARINC 424 supplement cannot
be read from the file itself, so choose it with `-s`. `V22` is the default. Records still
parse under a newer version, but fields whose layout changed are silently lost: read the FAA
CIFP (ARINC 424-19) as V22 and runway threshold crossing heights and some procedure altitude
descriptors disappear, so pass `-s 19` for it. Airway and procedure legs are grouped in file order. An airway can
cross fix ICAO regions within the same segment. An `E` in the second position of its waypoint description ends the
segment at that fix, even when the next record has the same route identifier and customer area. An airport view waits
until the end of the input for its runway and procedure records. Selected-class lines that are not 132 characters long
are skipped and counted on standard error.

Airway, procedure and controlled airspace views need fixes and navaids that can appear anywhere in the input: an airport's
runways and localizers follow its procedures, and files sorted by customer area list Canadian procedures
before the US enroute waypoints they use. A file given with `-f` is therefore read twice, first indexing
only fixes and navaids, so each airway or procedure is shown as soon as it ends. Standard input can be
read only once, so there an airway, procedure or controlled airspace is held until all its fixes have been read, along with
any matches after it to keep file order; anything still unresolved is shown at the end of the input.

XML is read with the JDK's StAX parser rather than `boogie-xml`, without XSD validation,
buffering one selected record subtree at a time, so incomplete or invalid records are still shown.
The only references resolved are fix and navaid coordinates and controlled airspace centers. Fixes are often defined
after the records that use them, so procedure, airway and controlled airspace views of a file read it twice, first
indexing coordinates; from standard input, they are shown at the end of the document. The views follow Boogie's v23_4 XML model. EXI input is not supported,
and ZIP archives are read only as DAFIF releases.

Record output goes to standard output; diagnostics go to standard error. Both are UTF-8 whatever the locale, so
symbols such as `—`, `°` and `→` are not written as `?` where the locale is not UTF-8, e.g. `LANG=C`. Exit codes are `0`
for success (including no matches), `1` for input/output or XML errors, and `2` for invalid
arguments, including a class the chosen ARINC 424 supplement does not define.

## Development

Run the tests with `./gradlew test`. The CLI is not published to Maven Central or any other Maven
repository; distribute it with `install`, `installDist`, `distZip` or `distTar`.

### Real-data tests

Two suites read complete real data sets, which `./gradlew test` does not:

- `./gradlew smoke` runs the installed `boogie` command, as users get it, and checks exit codes and known
  output lines, e.g. that FAA CIFP, Lido and DAFIF all place GOSHI and the IBOS localizer at the same
  coordinates. The checks are in `.github/scripts/smoke.sh`.
- `./gradlew integration` runs the `INTEGRATION`-tagged JUnit tests in `IntegrationTest`, which check whole
  files in-process: every procedure and airway leg in CIFP, the Lido world file and DAFIF has its fix's and
  navaid's coordinates (the Lido US extract misses only foreign records it lacks); every view reads all of
  CIFP and DAFIF without error; and a file read in two passes prints exactly what standard input prints.

Both use the data `.github/scripts/fetch-smoke-data.sh` puts in `build/smoke-data` (choose another
directory with `-PsmokeData=DIR`), skipping files already there:

| Data | Source | Access |
| --- | --- | --- |
| FAA CIFP 2101 (`cifp-2101.dat.gz`), randomized v23_4 XML (`gibberish-sample.xml`) | `mitre-public/boogie` LFS, pinned to a commit | public |
| Lido 424-22 world file and US extract, DAFIF 2601 zip and a flat DAFIF subset | `mitre-tdp/boogie-test`, pinned to a commit | SSH access to that repository |

Without access to `mitre-tdp/boogie-test`, its checks are skipped. Update the expected lines in both suites
and the pinned commits together when the data changes.

The `real data` workflow (`.github/workflows/smoke.yml`) runs both on every push and pull request. It reads `mitre-tdp/boogie-test` with the
`BOOGIE_TESTS_PRIVATE_KEYS` secret, an SSH deploy key for that repository, and then requires those checks
to pass (`SMOKE_REQUIRE_PRIVATE=1`). Without the secret, as for pull requests from forks, only the public
checks run.

### Dependency updates

Dependabot (`.github/dependabot.yml`) checks Maven Central daily and opens one pull request when Boogie
releases, updating `boogie` in `gradle/libs.versions.toml`, which is all a Boogie update needs. Its CI
runs the unit, integration and smoke tests against the new Boogie; merge it, then run the release
workflow, which numbers the release from 1 for the new Boogie version. Other Gradle dependencies are
grouped into a second daily pull request, and the pinned GitHub Actions into a weekly one.

Dependabot's pull requests read **Dependabot** secrets rather than Actions secrets, so add the same deploy
key as a Dependabot secret named `BOOGIE_TESTS_PRIVATE_KEYS` (Settings → Secrets and variables →
Dependabot); without it, their real-data tests skip the Lido and DAFIF data.

`src/test/resources/kbos-cifp-2101.xml` contains KBOS and its related data from the FAA CIFP 2101 cycle (`boogie-xml/src/test/resources/cifp-2101.dat.gz` in the Boogie repository),
converted with Boogie's `CifpXmlFixture` to the v23_4 JAXB model. It includes all supported KBOS terminal
records, airport-associated VHF navaids and controlled airspaces, and the transitive references
to enroute waypoints and navaid components. It contains 12 runways, 9 SIDs, 6 STARs, 17 approaches
(734 procedure legs), 150 terminal and 34 enroute waypoints, 25 VHF navaid components, 5 localizers,
and 4 controlled airspaces (10 boundary segments). All 838 references resolve to its 259 unique IDs.
JAXB and `OneshotXmlModelParser` round trips were checked when generating it. Like the full CIFP
export, this fixture omits unsupported record types and continuation records. Its validity dates
are January 28 through February 25, 2021.
