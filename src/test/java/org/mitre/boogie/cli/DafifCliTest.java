package org.mitre.boogie.cli;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mitre.tdp.boogie.dafif.DafifRecordType;

/**
 * DAFIF folder and zip input. DAFIF is distribution-restricted, so these tests build a small folder of synthetic records
 * for a fictional airport, KZZZ, laid out like an extracted DAFIF 8.1 release, and zip it as needed.
 */
class DafifCliTest {

  @TempDir
  Path temp;

  private Path dafif;

  @BeforeEach
  void writeDafif() {
    dafif = temp.resolve("DAFIF8_1");
    Path base = dafif.resolve("DAFIFT");

    write(base, "ARPT/ARPT.TXT", DafifRecordType.ARPT,
        row("airportIdentification", "ZZ00001", "name", "SAMPLE FIELD", "icaoCode", "KZZZ",
            "faaHostCountryIdentifier", "ZZZ", "degreesLatitude", "40.500000", "degreesLongitude", "-75.250000",
            "elevation", "00120", "airportType", "A", "magneticVariation", "W012030 0125"),
        row("airportIdentification", "ZZ00002", "name", "OTHER FIELD", "icaoCode", "KYYY",
            "degreesLatitude", "41.000000", "degreesLongitude", "-76.000000", "elevation", "U"));

    write(base, "ARPT/RWY.TXT", DafifRecordType.RWY,
        row("airportIdentification", "ZZ00001", "highEndIdentifier", "27", "lowEndIdentifier", "09",
            "highEndMagneticHeading", "272.0", "lowEndMagneticHeading", "92.0", "length", "08000", "width", "00150",
            "surface", "ASP", "highEndDegreesLatitude", "40.500000", "highEndDegreesLongitude", "-75.200000",
            "highEndElevation", "118.5", "lowEndDegreesLatitude", "40.500000", "lowEndDegreesLongitude", "-75.300000",
            "lowEndElevation", "120.0", "lowEndDisplacedThreshold", "0500"),
        row("airportIdentification", "ZZ00002", "highEndIdentifier", "36", "lowEndIdentifier", "18",
            "length", "03000"));

    write(base, "ARPT/ILS.TXT", DafifRecordType.ILS,
        row("airportIdentification", "ZZ00001", "runwayIdentifier", "09", "componentType", "Z",
            "navaidFrequency", "110300M", "degreesLatitude", "40.500000", "degreesLongitude", "-75.190000",
            "ilsNavaidIdentifier", "IZZZ", "ilsMlsCategory", "1", "ilsBearingCourse", "92.0"),
        row("airportIdentification", "ZZ00001", "runwayIdentifier", "09", "componentType", "G",
            "navaidFrequency", "335000M", "degreesLatitude", "40.501000", "degreesLongitude", "-75.290000",
            "ilsGlideSlopeAngle", "3.00", "thresholdCrossingHeight", "55"));

    write(base, "NAV/NAV.TXT", DafifRecordType.NAV,
        row("navaidIdentifier", "ZZV", "navaidType", "4", "countryCode", "US", "name", "SAMPLE",
            "icaoRegion", "KZ", "navaidFrequencyNav", "113500M", "navaidChannel", "082X",
            "degreesLatitude", "40.600000", "degreesLongitude", "-75.100000", "ilsNavaidElevation", "U",
            "magneticVariation", "W012030 0125"),
        row("navaidIdentifier", "ZN", "navaidType", "5", "countryCode", "US", "name", "BEACON",
            "navaidFrequencyNav", "375000K", "degreesLatitude", "40.400000", "degreesLongitude", "-75.400000"));

    write(base, "WPT/WPT.TXT", DafifRecordType.WPT,
        row("waypointIdentifierWptIdent", "ALPHA", "countryCode", "US", "waypointType", "R",
            "waypointDescriptionName", "ALPHA", "icaoCode", "KZZZ", "waypointUsageCode", "T",
            "degreesLatitude", "40.550000", "degreesLongitude", "-75.450000"),
        row("waypointIdentifierWptIdent", "BRAVO", "countryCode", "US", "waypointType", "W",
            "icaoCode", "K6", "degreesLatitude", "40.700000", "degreesLongitude", "-75.000000"));

    write(base, "ATS/ATS.TXT", DafifRecordType.ATS,
        row("atsIdentifier", "J999", "atsRouteSequenceNumber", "10", "atsRouteDirection", "E", "atsRouteType", "W",
            "icaoCode", "KZNY", "level", "H", "waypoint1WaypointIdentifierWptIdent", "ZZV",
            "waypoint2WaypointIdentifierWptIdent", "BRAVO", "atsRouteOutboundMagneticCourse", "075.0",
            "atsRouteDistance", "35.5", "minimumAltitude", "FL180", "upperLimit", "FL450", "lowerLimit", "FL180",
            "waypoint1DegreesLatitude", "40.600000", "waypoint1DegreesLongitude", "-75.100000",
            "waypoint2DegreesLatitude", "40.700000", "waypoint2DegreesLongitude", "-75.000000"),
        row("atsIdentifier", "J999", "atsRouteSequenceNumber", "20", "atsRouteDirection", "E", "atsRouteType", "W",
            "icaoCode", "KZNY", "waypoint1WaypointIdentifierWptIdent", "BRAVO",
            "waypoint2WaypointIdentifierWptIdent", "CHARL", "atsRouteDistance", "20.0",
            "waypoint1DegreesLatitude", "40.700000", "waypoint1DegreesLongitude", "-75.000000"),
        row("atsIdentifier", "V1", "atsRouteSequenceNumber", "10", "waypoint1WaypointIdentifierWptIdent", "ZN",
            "waypoint2WaypointIdentifierWptIdent", "ZZV"));

    write(base, "TRM/TRM_PAR.TXT", DafifRecordType.TRM_PAR,
        row("airportIdentification", "ZZ00001", "terminalProcedureType", "2", "terminalIdentifier", "ALPHA1 ALPHA 1",
            "icaoCode", "KZZZ"),
        row("airportIdentification", "ZZ00001", "terminalProcedureType", "3", "terminalIdentifier", "I09    ILS RW09",
            "icaoCode", "KZZZ"),
        row("airportIdentification", "ZZ00001", "terminalProcedureType", "3", "terminalIdentifier", "G27    RNAV (GPS) RW27",
            "icaoCode", "KZZZ"));

    write(base, "TRM/TRM_SEG.TXT", DafifRecordType.TRM_SEG,
        leg("2", "ALPHA1 ALPHA 1", "10", "2", "", "VA", "", "terminalMagneticCourse", "92.0",
            "altitudeDescription", "+", "altitude1", "00620"),
        leg("2", "ALPHA1 ALPHA 1", "20", "2", "", "DF", "ALPHA", "waypointDegreesLatitude", "40.550000", "waypointDegreesLongitude", "-75.450000"),
        leg("3", "G27    RNAV (GPS) RW27", "10", "R", "", "IF", "BRAVO", "altitude1", "03000"),
        leg("3", "I09    ILS RW09", "10", "A", "ZZV", "IF", "ZZV", "altitude1", "04000", "speedLimit1", "210",
            "waypointDegreesLatitude", "40.600000", "waypointDegreesLongitude", "-75.100000"),
        leg("3", "I09    ILS RW09", "20", "A", "ZZV", "TF", "ALPHA", "altitudeDescription", "+", "altitude1", "03000",
            "waypointDegreesLatitude", "40.550000", "waypointDegreesLongitude", "-75.450000"),
        leg("3", "I09    ILS RW09", "10", "I", "", "IF", "ALPHA", "altitudeDescription", "J", "altitude1", "03000",
            "altitude2", "01900", "navaid1Identifier", "IZZZ", "fix1Bearing", "272.0", "fix1Distance", "8.0",
            "navaid1DegreesLatitude", "40.500000", "navaid1DegreesLongitude", "-75.190000",
            "waypointDegreesLatitude", "40.550000", "waypointDegreesLongitude", "-75.450000"),
        leg("3", "I09    ILS RW09", "20", "I", "", "CF", "RW09", "terminalMagneticCourse", "92.0", "distance", "8.0",
            "altitude1", "00170"),
        leg("3", "I09    ILS RW09", "30", "I", "", "HM", "ZZV", "terminalSegmentTurnDirection", "R",
            "terminalMagneticCourse", "272.0", "distance", "4.0", "altitudeDescription", "+", "altitude1", "04000",
            "waypointDegreesLatitude", "40.600000", "waypointDegreesLongitude", "-75.100000"));

    write(base, "BDRY/BDRY_PAR.TXT", DafifRecordType.BDRY_PAR,
        row("boundaryIdentification", "ZZ00010", "boundaryType", "07", "name", "SAMPLE FIELD CTLZ", "icaoCode", "KZ",
            "controllingAuthority", "SAMPLE TOWER", "airspaceClass", "D", "upperAltitude", "02500AMSL",
            "lowerAltitude", "SURFACE"));
    write(base, "BDRY/BDRY.TXT", DafifRecordType.BDRY,
        row("boundaryIdentification", "ZZ00010", "segmentNumber", "10", "shape", "C", "latitude0", "40.500000",
            "longitude0", "-75.250000", "radius1", "4.30"));

    write(base, "SUAS/SUAS_PAR.TXT", DafifRecordType.SUAS_PAR,
        row("suasIdentification", "ZZR001", "specialUseAirspaceType", "R", "name", "SAMPLE RANGE", "icaoCode", "KZ",
            "upperAltitude", "FL180", "lowerAltitude", "GND", "suasEffectiveTimes", "SR-SS"));
    write(base, "SUAS/SUAS.TXT", DafifRecordType.SUAS,
        row("suasIdentification", "ZZR001", "segmentNumber", "10", "shape", "G", "latitude1", "40.000000",
            "longitude1", "-75.000000", "latitude2", "40.100000", "longitude2", "-75.000000"),
        row("suasIdentification", "ZZR001", "segmentNumber", "20", "shape", "R", "latitude1", "40.100000",
            "longitude1", "-75.000000", "latitude2", "40.000000", "longitude2", "-75.000000", "latitude0", "40.050000",
            "longitude0", "-75.000000", "radius1", "3.00"));
  }

  @Test
  void showsAnAirportWithItsRunwaysAndProcedures() {
    Result result = run("-f", dafif.toString(), "-c", "Airport", "-i", "KZZZ");

    assertAll(
        () -> assertEquals(0, result.status(), result.err()),
        () -> assertEquals("""
            KZZZ — SAMPLE FIELD
              Coordinates: 40.500000, -75.250000 | Elevation: 120 ft
              DAFIF ID: ZZ00001 | FAA/host ID: ZZZ | Type: civil | Magnetic variation: 12.1° W
              Runways: 09/27
              SIDs (1): ALPHA1
              Approaches (2): G27, I09
            """, result.text()),
        () -> assertEquals("", result.err())
    );
  }

  @Test
  void matchesAirportsByIcaoDafifOrHostIdentifier() {
    for (String identifier : List.of("kzzz", "ZZ00001", "ZZZ")) {
      assertTrue(run("-f", dafif.toString(), "-c", "airport", "-i", identifier).out().startsWith("KZZZ — SAMPLE FIELD"),
          identifier);
    }
    Result all = run("-f", dafif.toString(), "-c", "Airport");
    assertAll(
        () -> assertTrue(all.out().contains("KYYY — OTHER FIELD"), all.out()),
        () -> assertTrue(all.out().contains("Elevation: -"), "U is unknown, not a number: " + all.out())
    );
  }

  @Test
  void findsDafiftFilesInFoldersAndZipArchives() throws IOException {
    // A flat folder has one file per name, so it is copied before the same-named decoys are added.
    Path flat = temp.resolve("flat");
    try (var files = Files.walk(dafif.resolve("DAFIFT"))) {
      for (Path file : files.filter(Files::isRegularFile).toList()) {
        Files.createDirectories(flat);
        Files.copy(file, flat.resolve(file.getFileName().toString().toLowerCase(Locale.ROOT)));
      }
    }
    addDecoys(dafif);
    copy(dafif, temp.resolve("release").resolve("DAFIF8_1_2601"));

    List<Path> sources = List.of(
        dafif,
        dafif.resolve("DAFIFT"),
        temp.resolve("release"),
        flat,
        zip(dafif, temp.resolve("DAFIF8_1_2601.zip"), "DAFIF8_1/"),
        zip(dafif, temp.resolve("renamed.zip"), "DAFIF8_1_2601/"),
        zip(dafif.resolve("DAFIFT"), temp.resolve("bare.zip"), "")
    );
    for (Path source : sources) {
      Result airport = run("-f", source.toString(), "-c", "Airport", "-i", "KZZZ");
      Result approach = run("-f", source.toString(), "-c", "Approach", "-i", "KZZZ/G27");
      assertAll(
          source.toString(),
          () -> assertEquals(0, airport.status(), airport.err()),
          () -> assertTrue(airport.out().startsWith("KZZZ — SAMPLE FIELD"), "not T_TRANS: " + airport.out()),
          () -> assertTrue(airport.out().contains("Approaches (2): G27, I09"), "not TRMH: " + airport.out()),
          () -> assertTrue(approach.out().startsWith("KZZZ G27 — Approach: RNAV (GPS) RW27 (1 leg)"), approach.out())
      );
    }
  }

  @Test
  void locatesEachFileBelowDafiftRatherThanInChangeOrHeliportFolders() throws IOException {
    addDecoys(dafif);

    try (DafifSource source = DafifSource.zip(zip(dafif, temp.resolve("DAFIF8_1_2601.zip"), "DAFIF8_1/"))) {
      assertAll(
          () -> assertEquals("DAFIF8_1/DAFIFT/ARPT/ARPT.TXT", source.locations().get(DafifRecordType.ARPT)),
          () -> assertEquals("DAFIF8_1/DAFIFT/TRM/TRM_PAR.TXT", source.locations().get(DafifRecordType.TRM_PAR)),
          () -> assertEquals("DAFIF8_1/DAFIFT/SUAS/SUAS.TXT", source.locations().get(DafifRecordType.SUAS)),
          () -> assertFalse(source.locations().containsKey(DafifRecordType.ADD_RWY), "SUPPH is not SUPP")
      );
    }
  }

  @Test
  void showsProcedureLegsGroupedByTransition() {
    Result result = run("-f", dafif.toString(), "-c", "Approach", "-i", "KZZZ/I09");

    assertEquals("""
        KZZZ I09 — Approach: ILS RW09 (5 legs)
          Transition ZZV (type A, approach transition)
            010 IF ZZV    40.600000, -75.100000    alt 4000  spd 210 kt
            020 TF ALPHA  40.550000, -75.450000    alt +3000
          Common route (type I, ILS)
            010 IF ALPHA  40.550000, -75.450000    alt J3000/1900  nav IZZZ 272°/8 NM @ 40.500000, -75.190000
            020 CF RW09                            crs 92°  dist 8 NM  alt 170
            030 HM ZZV    40.600000, -75.100000    turn R  crs 272°  dist 4 NM  alt +4000
        """, result.text());
  }

  @Test
  void selectsProceduresByTypeAndIdentifier() {
    Result sids = run("-f", dafif.toString(), "-c", "Sid", "-i", "KZZZ");
    Result approaches = run("-f", dafif.toString(), "-c", "Approach", "-i", "ZZ00001");
    Result byCode = run("-f", dafif.toString(), "-c", "Procedure", "-i", "alpha1");

    assertAll(
        () -> assertTrue(sids.out().startsWith("KZZZ ALPHA1 — SID: ALPHA 1 (2 legs)"), sids.out()),
        () -> assertTrue(sids.out().contains("010 VA -" + " ".repeat(31) + "crs 92°  alt +620"), sids.out()),
        () -> assertFalse(sids.out().contains("Approach"), sids.out()),
        () -> assertEquals(2, approaches.out().split("Approach:").length - 1, approaches.out()),
        () -> assertTrue(byCode.out().startsWith("KZZZ ALPHA1 — SID"), byCode.out())
    );
  }

  @Test
  void showsRunwaysAndIlsComponentsByAirportAndRunway() {
    Result runway = run("-f", dafif.toString(), "-c", "Runway", "-i", "KZZZ/RW27");
    Result ils = run("-f", dafif.toString(), "-c", "Ils", "-i", "KZZZ/09");
    Result localizer = run("-f", dafif.toString(), "-c", "Localizer", "-i", "IZZZ");

    assertAll(
        () -> assertEquals("""
            KZZZ 09/27
              Length: 8000 ft | Width: 150 ft | Surface: ASP
              09: 40.500000, -75.300000 | Elevation: 120 ft | Magnetic heading: 92° | Displaced threshold: 500 ft
              27: 40.500000, -75.200000 | Elevation: 118.5 ft | Magnetic heading: 272°
            """, runway.text()),
        () -> assertTrue(ils.out().contains("KZZZ RW09 — Localizer IZZZ"), ils.out()),
        () -> assertTrue(ils.out().contains("Frequency: 110.30 MHz"), ils.out()),
        () -> assertTrue(ils.out().contains("KZZZ RW09 — Glide slope"), ils.out()),
        () -> assertTrue(ils.out().contains("Glide slope: 3° | TCH: 55 ft"), ils.out()),
        () -> assertTrue(localizer.out().startsWith("KZZZ RW09 — Localizer IZZZ"), localizer.out()),
        () -> assertFalse(localizer.out().contains("Glide slope"), localizer.out())
    );
  }

  @Test
  void showsNavaidsAndWaypoints() {
    Result vor = run("-f", dafif.toString(), "-c", "Navaid", "-i", "ZZV");
    Result ndb = run("-f", dafif.toString(), "-c", "Navaid", "-i", "ZN");
    Result terminal = run("-f", dafif.toString(), "-c", "Waypoint", "-i", "KZZZ");

    assertAll(
        () -> assertEquals("""
            ZZV — SAMPLE
              Coordinates: 40.600000, -75.100000 | Frequency: 113.50 MHz | Type: VOR-DME
              Country: US | ICAO region: KZ | Channel: 082X | Magnetic variation: 12.1° W
            """, vor.text()),
        () -> assertTrue(ndb.out().contains("Frequency: 375 kHz | Type: NDB"), ndb.out()),
        () -> assertTrue(terminal.out().startsWith("ALPHA\n") || terminal.out().startsWith("ALPHA\r\n"), terminal.out()),
        () -> assertFalse(terminal.out().contains("BRAVO"), terminal.out())
    );
  }

  @Test
  void showsAirwaySegmentsInOrder() {
    Result result = run("-f", dafif.toString(), "-c", "Airway", "-i", "J999");

    assertEquals("""
        J999 — Airway (2 segments)
          ICAO: KZNY | Type: W | Level: H
            0010 E ZZV    40.600000, -75.100000   → BRAVO  40.700000, -75.000000    crs 75°  dist 35.5 NM  min FL180  lower FL180  upper FL450
            0020 E BRAVO  40.700000, -75.000000   → CHARL                           dist 20 NM
        """, result.text());
  }

  @Test
  void showsAirspacesWithTheirSegments() {
    Result boundary = run("-f", dafif.toString(), "-c", "Boundary", "-i", "ZZ00010");
    Result suas = run("-f", dafif.toString(), "-c", "Suas", "-i", "SAMPLE RANGE");

    assertAll(
        () -> assertEquals("""
            ZZ00010 — SAMPLE FIELD CTLZ
              Type: control zone | ICAO: KZ | Class: D | Controlling authority: SAMPLE TOWER
              Altitude: SURFACE to 02500AMSL
              Segments (1):
                0010 C circle  center 40.500000, -75.250000  radius 4.3 NM
            """, boundary.text()),
        () -> assertEquals("""
            ZZR001 — SAMPLE RANGE
              Type: restricted | ICAO: KZ
              Altitude: GND to FL180 | Times: SR-SS
              Segments (2):
                0010 G generalized  40.000000, -75.000000 → 40.100000, -75.000000
                0020 R clockwise arc  40.100000, -75.000000 → 40.000000, -75.000000  center 40.050000, -75.000000  radius 3 NM
            """, suas.text())
    );
  }

  @Test
  void listsEveryFieldForDafifFileNames() {
    Result result = run("-f", dafif.toString(), "-c", "trm_par", "-i", "KZZZ", "-n", "1");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().startsWith("ZZ00001 KZZZ"), result.out()),
        () -> assertTrue(result.out().contains("terminalIdentifier=ALPHA1 ALPHA 1"), result.out()),
        () -> assertFalse(result.out().contains("I09"), "limited to one match: " + result.out())
    );
  }

  @Test
  void toleratesCrlfLineEndingsAndMalformedValues() throws IOException {
    Path nav = dafif.resolve("DAFIFT/NAV/NAV.TXT");
    String text = Files.readString(nav, StandardCharsets.ISO_8859_1).replace("113500M", "BAD").replace("\n", "\r\n");
    Files.writeString(nav, text, StandardCharsets.ISO_8859_1);

    Result result = run("-f", dafif.toString(), "-c", "Navaid", "-i", "ZZV");

    assertAll(
        () -> assertEquals(0, result.status(), result.err()),
        () -> assertTrue(result.out().contains("Frequency: BAD | Type: VOR-DME"), result.out()),
        () -> assertTrue(result.out().contains("Magnetic variation: 12.1° W\n")
            || result.out().contains("Magnetic variation: 12.1° W\r\n"), result.out())
    );
  }

  @Test
  void reportsUsageAndInputErrors() throws IOException {
    Path notDafif = Files.createDirectories(temp.resolve("empty"));
    Files.writeString(notDafif.resolve("README.txt"), "not DAFIF");
    Files.delete(dafif.resolve("DAFIFT/SUAS/SUAS.TXT"));

    Result unknownClass = run("-f", dafif.toString(), "-c", "Bogus");
    Result wrongFolder = run("-f", notDafif.toString(), "-c", "Airport");
    Path otherZip = zip(temp.resolve("empty"), temp.resolve("other.zip"), "");
    Result wrongZip = run("-f", otherZip.toString(), "-c", "Airport");
    Result zipOnStdin = runWithInput(Files.readAllBytes(otherZip), "-f", "-", "-c", "Airport");
    Result missingFile = run("-f", dafif.toString(), "-c", "Suas");
    Result noMatch = run("-f", dafif.toString(), "-c", "Airport", "-i", "KXXX");
    Result list = run("--list-records");

    assertAll(
        () -> assertEquals(2, unknownClass.status()),
        () -> assertTrue(unknownClass.err().contains("DAFIF has no Bogus records; choose from Airport, Runway"),
            unknownClass.err()),
        () -> assertEquals(1, wrongFolder.status()),
        () -> assertTrue(wrongFolder.err().contains("is a folder but holds no DAFIF files"), wrongFolder.err()),
        () -> assertEquals(1, wrongZip.status()),
        () -> assertTrue(wrongZip.err().contains("ZIP archives are read only as DAFIF releases"), wrongZip.err()),
        () -> assertEquals(1, zipOnStdin.status()),
        () -> assertTrue(zipOnStdin.err().contains("not from standard input"), zipOnStdin.err()),
        () -> assertEquals(1, missingFile.status()),
        () -> assertTrue(missingFile.err().contains("no DAFIFT/SUAS/SUAS.TXT found"), missingFile.err()),
        () -> assertEquals(0, noMatch.status()),
        () -> assertEquals("boogie: no matching Airport records for identifier KXXX in DAFIF.", noMatch.err().strip()),
        () -> assertTrue(list.out().contains("DAFIF: Airport, Runway, Ils, Navaid"), list.out()),
        () -> assertFalse(list.out().contains(", ILS,"), "ILS is listed once, as Ils: " + list.out()),
        () -> assertTrue(list.out().contains("TRM_PAR, TRM_SEG"), list.out())
    );
  }

  private static Map<String, String> row(String... pairs) {
    Map<String, String> fields = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      fields.put(pairs[i], pairs[i + 1]);
    }
    return fields;
  }

  private static Map<String, String> leg(String procedure, String identifier, String sequence, String type,
      String transition, String track, String fix, String... more) {
    Map<String, String> fields = row("airportIdentification", "ZZ00001", "terminalProcedureType", procedure,
        "terminalIdentifier", identifier, "terminalSequenceNumber", sequence, "terminalApproachType", type,
        "transitionIdentifier", transition, "icaoCode", "KZZZ", "trackDescriptionCode", track,
        "termSegWaypointIdentifier", fix);
    fields.putAll(row(more));
    return fields;
  }

  /**
   * Writes a DAFIF file: a header line, then one tab-separated line per row in the field order of the record spec.
   */
  @SafeVarargs
  private static void write(Path base, String file, DafifRecordType type, Map<String, String>... rows) {
    List<String> fields = DafifReader.fieldNames(type);
    for (Map<String, String> row : rows) {
      row.keySet().forEach(field -> assertTrue(fields.contains(field), type + " has no field " + field));
    }

    List<String> lines = new ArrayList<>();
    lines.add(String.join("\t", fields.stream().map(String::toUpperCase).toList()));
    for (Map<String, String> row : rows) {
      lines.add(String.join("\t", fields.stream().map(field -> row.getOrDefault(field, "")).toList()));
    }
    try {
      Path path = base.resolve(file);
      Files.createDirectories(path.getParent());
      Files.write(path, lines, StandardCharsets.ISO_8859_1);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Adds files that share names with current DAFIF files: {@code T_TRANS} changes, heliport procedures and heliport
   * supplementary runways. A release has these beside {@code DAFIFT}; none of them should be read.
   */
  private static void addDecoys(Path release) {
    Map<String, String> other = row("airportIdentification", "ZZ00001", "name", "CHANGED FIELD", "icaoCode", "KZZZ");
    write(release, "T_TRANS/ARPT/ARPT.TXT", DafifRecordType.ARPT, other);
    write(release.resolve("DAFIFT"), "TRMH/TRM_PAR.TXT", DafifRecordType.TRM_PAR,
        row("airportIdentification", "ZZ00001", "terminalProcedureType", "3", "terminalIdentifier", "H09 COPTER"));
    write(release.resolve("DAFIFT"), "SUPPH/ADD_RWY.TXT", DafifRecordType.ADD_RWY,
        row("airportIdentification", "ZZ00001", "icaoCode", "KZZZ"));
  }

  private static void copy(Path from, Path to) throws IOException {
    try (var files = Files.walk(from)) {
      for (Path file : files.filter(Files::isRegularFile).toList()) {
        Path target = to.resolve(from.relativize(file).toString());
        Files.createDirectories(target.getParent());
        Files.copy(file, target);
      }
    }
  }

  /**
   * Zips a folder's files under a prefix, with directory entries, as DAFIF releases are distributed.
   */
  private static Path zip(Path folder, Path archive, String prefix) throws IOException {
    try (var files = Files.walk(folder); ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
      for (Path path : files.sorted().toList()) {
        String name = prefix + folder.relativize(path).toString().replace('\\', '/');
        if (Files.isDirectory(path)) {
          if (!name.isEmpty() && !name.equals(prefix)) {
            zip.putNextEntry(new ZipEntry(name + "/"));
            zip.closeEntry();
          }
          continue;
        }
        zip.putNextEntry(new ZipEntry(name));
        Files.copy(path, zip);
        zip.closeEntry();
      }
    }
    return archive;
  }

  private static Result run(String... arguments) {
    return runWithInput(new byte[0], arguments);
  }

  private static Result runWithInput(byte[] input, String... arguments) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();

    int status = BoogieCli.run(
        arguments,
        new ByteArrayInputStream(input),
        new PrintStream(out, true, StandardCharsets.UTF_8),
        new PrintStream(err, true, StandardCharsets.UTF_8)
    );

    return new Result(status, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
  }

  private record Result(int status, String out, String err) {

    /**
     * Standard output with platform line separators normalized, for comparison with text blocks.
     */
    String text() {
      return out.replace("\r\n", "\n");
    }
  }
}
