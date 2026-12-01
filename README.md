# Boogie CLI

`boogie` is a command-line viewer built on [Boogie](https://github.com/mitre-public/boogie)'s
`boogie-arinc` parsers. Print compact views of ARINC 424 records from the command line, from either ARINC 424 XML
or legacy fixed-width (132-column) text:

```shell
boogie -f file.xml -c Airport -i KBOS
boogie -f cifp-2101.dat -s 19 -c Airport -i KBOS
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

Procedures and airways show one line per leg:

```text
$ boogie -f cifp-2101.dat -s 19 -c Approach -i KBOS/I04R
KBOS I04R — Approach (8 legs)
  Transition GOSHI (route type A)
    010 IF GOSHI  alt @6000  spd -210 kt
    020 TF WINNI  alt +4000
  Common route (route type I)
    010 IF WINNI  alt J4000/1700  nav IBOS 214.7°/16.9 NM
    011 CF NABBO  crs 35°  dist 5 NM  alt +3000  nav IBOS 214.7°/11.9 NM
    ...
```

Coordinates are latitude, longitude in decimal degrees, rounded to six decimal places.
Missing values appear as `-`.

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

The CLI's version is the Boogie version it is built against: `boogie` in `gradle/libs.versions.toml`
sets both the `boogie-arinc` dependency and the CLI version. CLI-only releases against the same Boogie
version add a revision suffix, set with `cliRevision` in `gradle.properties`:

| Release | `boogie` | `cliRevision` | Version |
| --- | --- | --- | --- |
| New Boogie version | `8.1.0` | (empty) | `8.1.0` |
| CLI fix, same Boogie | `8.1.0` | `1` | `8.1.0-1` |
| Another CLI fix | `8.1.0` | `2` | `8.1.0-2` |
| Next Boogie version | `8.2.0` | (empty) | `8.2.0` |

Clear `cliRevision` whenever the Boogie version changes. Tag each release `v<version>`, e.g. `v8.1.0-1`.

## Options

| Option | Meaning |
| --- | --- |
| `-f`, `--file` | Required input file; use `-` for standard input. XML or text is detected from the content, and gzip input is decompressed. |
| `-c`, `--class` | Required record class, case-insensitive. `-r`/`--record` is accepted as an alias. |
| `-i`, `--id` | Exact, case-insensitive identifier match (see below). |
| `-s`, `--supplement` | ARINC 424 supplement used to parse text: `18`–`22` (or `V18`–`V22`), or the `_NAV`/`_AIRSPACE` variants such as `V22_NAV`. Defaults to `V22`. Use `19` for the FAA CIFP; see [Reading behavior](#reading-behavior). Ignored for XML. |
| `-n`, `--limit` | Positive maximum number of matches to print. |
| `--list-records` | List the XML classes and the text classes for the `-s` supplement. |
| `-v`, `--version` | Show the CLI version and the `boogie-arinc` version it was built with, e.g. `boogie 8.1.0-1 (boogie-arinc 8.1.0)`. |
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
`VhfNavaid`, `Airway`, `Sid`, `Star`, `Approach`, `Procedure` (all three), and
`HoldingPattern` (text only). The views print the same record the same way in either format, so
XML and text from the same cycle can be compared line by line. Remaining differences come from
the data: XML splits an approach's final and missed segments, puts the glide slope intercept on
the final approach rather than in a `J` altitude descriptor, and keeps a collocated VOR and DME
as separate `vhfNavaid` records, distinguished by `Type`.

In XML, `Waypoint` covers `waypoint` and `terminalWaypoint`, `Ndb` covers `ndb` and
`terminalNdb`, and `Localizer`/`Ils` selects `localizerGlideslope`. Any other element name gets
a generic summary of its direct fields.

In text, every other record type in the chosen version is available by its Boogie spec name,
e.g. `LocalizerGlideSlope` (or `Localizer`/`Ils`), `GnssLandingSystem` (`Gls`), `Helipad`,
`FirUir`, `ControlledAirspace`, `RestrictiveAirspace`, `AirportPrimaryExtension` and `Header01`
(`Header`). These print every populated field; values the version's field spec cannot decode
are shown raw and marked `(unparsed)`.

`-i` matches a record's own identifier, its airport when it has one (in XML, the enclosing
`airport` or `heliport`), or `AIRPORT/IDENTIFIER`. Airports also match their IATA code. For
example, `-c Waypoint -i KBOS` lists KBOS terminal waypoints, and `-c Approach -i I04R` lists
I04R at every airport.

## Reading behavior

Text is streamed and only primary records of the selected class are parsed, using the
`RecordSpec`s that `boogie-arinc` defines for the chosen supplement. The ARINC 424 supplement cannot
be read from the file itself, so choose it with `-s`. `V22` is the default. Records still
parse under a newer version, but fields whose layout changed are silently lost: read the FAA
CIFP (ARINC 424-19) as V22 and runway threshold crossing heights and some procedure altitude
descriptors disappear, so pass `-s 19` for it. Airway and procedure legs are grouped while they are contiguous, as they are
in sorted ARINC 424 files. An airport view waits until the end of the input, because its
runway and procedure records follow it. Selected-class lines that are not 132 characters
long are skipped and counted on standard error.

XML is read with the JDK's StAX parser rather than `boogie-xml`, without XSD validation or
reference resolution, buffering one selected record subtree at a time, so incomplete or invalid
records are still shown. The views follow Boogie's v23_4 XML model. EXI and ZIP input are
not supported.

Record output goes to standard output; diagnostics go to standard error. Exit codes are `0`
for success (including no matches), `1` for input/output or XML errors, and `2` for invalid
arguments, including a class the chosen ARINC 424 supplement does not define.

## Development

Run the tests with `./gradlew test`. The CLI is not published to Maven Central or any other Maven
repository; distribute it with `install`, `installDist`, `distZip` or `distTar`.

`src/test/resources/kbos-cifp-2101.xml` contains KBOS and its related data from the FAA CIFP 2101 cycle (`boogie-xml/src/test/resources/cifp-2101.dat.gz` in the Boogie repository),
converted with Boogie's `CifpXmlFixture` to the v23_4 JAXB model. It includes all supported KBOS terminal
records, airport-associated VHF navaids and controlled airspaces, and the transitive references
to enroute waypoints and navaid components. It contains 12 runways, 9 SIDs, 6 STARs, 17 approaches
(734 procedure legs), 150 terminal and 34 enroute waypoints, 25 VHF navaid components, 5 localizers,
and 4 controlled airspaces (10 boundary segments). All 838 references resolve to its 259 unique IDs.
JAXB and `OneshotXmlModelParser` round trips were checked when generating it. Like the full CIFP
export, this fixture omits unsupported record types and continuation records. Its validity dates
are January 28 through February 25, 2021.
