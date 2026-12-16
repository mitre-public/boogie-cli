package org.mitre.boogie.cli;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fixed-width ARINC 424 input, using KBOS lines from the FAA CIFP 2101 cycle (ARINC 424-19).
 */
class ArincTextCliTest {

  private static final byte[] CIFP = resource("/kbos-cifp-2101.dat");

  private static final String CIFP_TEXT = new String(CIFP, StandardCharsets.ISO_8859_1);

  @Test
  void summarizesAnAirportWithItsRunwaysAndProcedures() {
    Result result = run(CIFP, "-f", "-", "-s", "V19", "-c", "Airport", "-i", "KBOS");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().startsWith("KBOS — GENERAL EDWARD LAWRENCE LOGAN"), result.out()),
        () -> assertTrue(result.out().contains("Coordinates: 42.362944, -71.006389 | Elevation: 19 ft"), result.out()),
        () -> assertTrue(result.out().contains("IATA: BOS | Magnetic variation: 15° W"), result.out()),
        () -> assertTrue(result.out().contains("Runways: RW04R"), result.out()),
        () -> assertTrue(result.out().contains("Approaches (1): I04R"), result.out()),
        () -> assertEquals("", result.err())
    );
  }

  @Test
  void matchesAnAirportByIataCodeWithoutCaseSensitivity() {
    Result result = run(CIFP, "-f", "-", "-s", "19", "-c", "airport", "-i", "bos");

    assertTrue(result.out().startsWith("KBOS — "), result.out());
  }

  @Test
  void groupsProcedureLegsByTransition() {
    Result result = run(CIFP, "-f", "-", "-s", "V19", "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().startsWith("KBOS I04R — Approach (4 legs)"), result.out()),
        () -> assertTrue(result.out().contains("Transition GOSHI (route type A)"), result.out()),
        () -> assertTrue(result.out().contains("010 IF GOSHI  42.036414, -71.163094    alt @6000  spd -210 kt"), result.out()),
        () -> assertTrue(result.out().contains("Common route (route type I)"), result.out()),
        () -> assertTrue(
            result.out().contains("011 CF NABBO  42.195189, -71.087000    crs 35°  dist 5 NM  alt +3000"
                + "  nav IBOS 214.7°/11.9 NM @ 42.382214, -70.996719"),
            result.out()
        )
    );
  }

  @Test
  void selectsRunwaysByAirportAndNavaidsByIdentifier() {
    Result runway = run(CIFP, "-f", "-", "-c", "Runway", "-i", "KBOS");
    Result vhf = run(CIFP, "-f", "-", "-c", "VhfNavaid", "-i", "BOS");

    assertAll(
        () -> assertTrue(runway.out().contains("KBOS RW04R"), runway.out()),
        () -> assertTrue(runway.out().contains("Length: 10006 ft | Width: 150 ft"), runway.out()),
        () -> assertTrue(runway.out().contains("Landing system: IBOS (category 3)"), runway.out()),
        () -> assertTrue(vhf.out().startsWith("BOS — BOSTON"), vhf.out()),
        () -> assertTrue(vhf.out().contains("Frequency: 112.70 MHz | Class: VDH"), vhf.out())
    );
  }

  @Test
  void readsGzipInputAndListsEveryFieldForOtherClasses() {
    Result result = run(gzip(CIFP), "-f", "-", "-c", "Header01");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().startsWith("Header01 — FAACIFP18"), result.out()),
        () -> assertTrue(result.out().contains("dataSupplierIdent=U.S.A. DOT FAA"), result.out())
    );
  }

  @Test
  void stopsAfterTheLimit() {
    Result result = run(CIFP, "-f", "-", "-c", "Procedure", "-n", "1");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertEquals(1, result.out().lines().filter(line -> !line.startsWith(" ")).count(), result.out())
    );
  }

  @Test
  void reportsTruncatedLinesOfTheSelectedClass() {
    String text = new String(CIFP, StandardCharsets.ISO_8859_1);
    String truncated = text.lines()
        .filter(line -> line.startsWith("SUSAD"))
        .findFirst()
        .orElseThrow()
        .substring(0, 100);

    Result result = run((text + truncated + "\n").getBytes(StandardCharsets.ISO_8859_1), "-f", "-", "-c", "VhfNavaid");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().startsWith("BOS — BOSTON"), result.out()),
        () -> assertTrue(result.err().contains("skipped 1 VhfNavaid line(s)"), result.err())
    );
  }

  @Test
  void showsTheMinimumSectorAltitudeCenterOnItsTransition() {
    // KBOS I04R's MSA center, BOS, is on its MILTT leg, which is not in the fixture; put it on NABBO's.
    Result result = run(text(withLeg(NABBO, line -> center(line, "BOS", ' '))), "-f", "-", "-s", "19",
        "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertTrue(result.out().lines().anyMatch("  Transition GOSHI (route type A)"::equals), result.out()),
        () -> assertTrue(result.out().lines().anyMatch("  Common route (route type I) | MSA center: BOS"::equals),
            result.out()),
        () -> assertFalse(result.out().contains("center BOS"), result.out())
    );
  }

  @Test
  void showsEachTransitionsOwnMinimumSectorAltitudes() {
    // The final approach refers to two MSAs about BOS, told apart by their multiple codes.
    List<String> text = withLeg(GOSHI, line -> center(line, "LWM", ' '));
    text = withLeg(NABBO, line -> center(line, "BOS", 'A'), text);
    text = withLeg(WINNI_FINAL, line -> center(line, "BOS", 'B'), text);
    String out = run(text(text), "-f", "-", "-s", "19", "-c", "Approach", "-i", "KBOS/I04R").out();

    assertAll(
        () -> assertTrue(out.lines().anyMatch("  Transition GOSHI (route type A) | MSA center: LWM"::equals), out),
        () -> assertTrue(out.lines().anyMatch("  Common route (route type I) | MSA center: BOS (B), BOS (A)"::equals),
            out)
    );
  }

  @Test
  void showsEachAircraftCategorysCodingOfATransitionSeparately() {
    // GOSHI coded twice from supplement 20 on, in column 26: for categories A and B (F), then for helicopters (H).
    List<String> goshi = CIFP_TEXT.lines().filter(line -> line.startsWith("SUSAP KBOSK6FI04R  AGOSHI")).toList();
    List<String> text = new java.util.ArrayList<>();
    for (String line : CIFP_TEXT.lines().toList()) {
      if (line.equals(goshi.get(0))) {
        goshi.forEach(leg -> text.add(leg.substring(0, 25) + "F" + leg.substring(26)));
        goshi.forEach(leg -> text.add(leg.substring(0, 25) + "H" + leg.substring(26)));
      } else if (!goshi.contains(line)) {
        text.add(line);
      }
    }
    String out = run(text(text), "-f", "-", "-s", "20", "-c", "Approach", "-i", "KBOS/I04R").out();

    assertAll(
        () -> assertTrue(out.contains(String.join(System.lineSeparator(),
            "  Transition GOSHI (route type A) | Aircraft: F (categories A, B)",
            "    010 IF GOSHI  42.036414, -71.163094    alt @6000  spd -210 kt",
            "    020 TF WINNI  42.117142, -71.124506    alt +4000",
            "  Transition GOSHI (route type A) | Aircraft: H (helicopters)",
            "    010 IF GOSHI  42.036414, -71.163094    alt @6000  spd -210 kt",
            "    020 TF WINNI  42.117142, -71.124506    alt +4000")), out),
        () -> assertTrue(out.lines().anyMatch("  Common route (route type I)"::equals), out)
    );
  }

  @Test
  void showsTheCenterOfAnArcOnItsLeg() {
    Result result = run(text(withLeg(NABBO, line -> center(line, "BOS", ' ').substring(0, 47) + "RF"
        + center(line, "BOS", ' ').substring(49))), "-f", "-", "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertTrue(result.out().contains("011 RF NABBO"), result.out()),
        () -> assertTrue(result.out().lines().filter(line -> line.contains("011 RF NABBO"))
            .allMatch(line -> line.contains("  center BOS")), result.out()),
        () -> assertFalse(result.out().contains("MSA center"), result.out())
    );
  }

  private static final String GOSHI = "SUSAP KBOSK6FI04R  AGOSHI 010GOSHI";
  private static final String WINNI_FINAL = "SUSAP KBOSK6FI04R  I      010WINNI";
  private static final String NABBO = "SUSAP KBOSK6FI04R  I      011NABBO";

  private static List<String> withLeg(String prefix, java.util.function.UnaryOperator<String> change) {
    return withLeg(prefix, change, CIFP_TEXT.lines().toList());
  }

  private static List<String> withLeg(String prefix, java.util.function.UnaryOperator<String> change,
      List<String> text) {
    return text.stream().map(line -> line.startsWith(prefix) ? change.apply(line) : line).toList();
  }

  /**
   * Sets a procedure leg's center fix (columns 107-116) to a VHF navaid in region K6, with a multiple code (column 112).
   */
  private static String center(String line, String identifier, char multipleCode) {
    return line.substring(0, 106) + String.format("%-5s%cK6D ", identifier, multipleCode) + line.substring(116);
  }

  @Test
  void showsFixCoordinatesDefinedAnywhereInTheAirportsRecords() {
    // Terminal waypoints moved after the legs, as runways and terminal NDBs follow procedures in sorted files.
    List<String> lines = CIFP_TEXT.lines().toList();
    List<String> waypoints = lines.stream().filter(line -> line.startsWith("SUSAP KBOSK6C")).toList();
    List<String> reordered = new ArrayList<>(lines.stream().filter(line -> !waypoints.contains(line)).toList());
    reordered.addAll(reordered.indexOf(reordered.stream().filter(line -> line.startsWith("SUSAD")).findFirst()
        .orElseThrow()), waypoints);

    Result result = run(text(reordered), "-f", "-", "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertTrue(result.out().contains("010 IF GOSHI  42.036414, -71.163094    alt @6000"), result.out()),
        () -> assertTrue(result.out().contains("011 CF NABBO  42.195189, -71.087000    crs 35°"), result.out())
    );
  }

  @Test
  void findsFixesThatFollowInLaterSectionsFromAFileOrStandardInput(@TempDir Path temp) throws IOException {
    // Terminal waypoints moved to the end, past the navaid section, as files sorted by customer area can place a
    // procedure's fixes. A file is indexed in a first pass; standard input holds the procedure until they are read.
    List<String> lines = CIFP_TEXT.lines().toList();
    List<String> waypoints = lines.stream().filter(line -> line.startsWith("SUSAP KBOSK6C")).toList();
    List<String> reordered = new ArrayList<>(lines.stream().filter(line -> !waypoints.contains(line)).toList());
    reordered.addAll(waypoints);
    Path file = Files.write(temp.resolve("reordered.dat"), text(reordered));

    Result fromFile = run(new byte[0], "-f", file.toString(), "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");
    Result fromInput = run(text(reordered), "-f", "-", "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertTrue(fromFile.out().contains("010 IF GOSHI  42.036414, -71.163094    alt @6000"), fromFile.out()),
        () -> assertTrue(fromFile.out().contains("nav IBOS 214.7°/11.9 NM @ 42.382214, -70.996719"), fromFile.out()),
        () -> assertEquals(fromFile.out(), fromInput.out())
    );
  }

  @Test
  void neverTakesAnotherAirportsRunwayForALegsFix(@TempDir Path temp) throws IOException {
    // KAAA, earlier in the input, has its own RW04R in region K6. KBOS's RW04R follows its procedures, as runways do,
    // so when a single pass reaches the end of I04R, whose last leg ends at RW04R, KAAA's is the only RW04R in K6 seen.
    List<String> lines = new ArrayList<>(CIFP_TEXT.lines().toList());
    String runway = lines.stream().filter(line -> line.startsWith("SUSAP KBOSK6GRW04R")).findFirst().orElseThrow();
    String nabbo = lines.stream().filter(line -> line.contains("011NABBOK6PC")).findFirst().orElseThrow();
    String localizer = lines.stream().filter(line -> line.startsWith("SUSAP KBOSK6IIBOS")).findFirst().orElseThrow();
    lines.remove(runway);
    // The localizer the legs name is moved ahead, so the runway is the only reference still unread.
    lines.remove(localizer);
    lines.add(lines.indexOf(lines.stream().filter(line -> line.startsWith("SUSAP KBOSK6F")).findFirst().orElseThrow()),
        localizer);
    lines.add(1, replace(runway, 7, "KAAA", 33, "N40000000W080000000"));
    lines.add(lines.indexOf(nabbo) + 1, replace(nabbo, 27, "020", 30, "RW04RK6PG"));
    // Another approach ends I04R before the runway is read.
    lines.add(lines.indexOf(nabbo) + 2, replace(nabbo, 14, "R04R  "));
    lines.add(lines.indexOf(nabbo) + 3, runway);
    Path file = Files.write(temp.resolve("runways.dat"), text(lines));

    Result fromInput = run(text(lines), "-f", "-", "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");
    Result fromFile = run(new byte[0], "-f", file.toString(), "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertTrue(fromInput.out().contains("020 CF RW04R  42.354042, -71.010353"), fromInput.out()),
        () -> assertEquals(fromInput.out(), fromFile.out())
    );
  }

  @Test
  void findsHelipadFixesAndGlsNavaids() {
    // A synthetic approach leg, copied from the NABBO leg, whose fix is a helipad (PH) and whose recommended navaid is
    // a GLS station (PT); both record types follow procedures in an airport's records. Helipad records exist from V21.
    List<String> lines = new ArrayList<>(CIFP_TEXT.lines().toList());
    String nabbo = lines.stream().filter(line -> line.contains("011NABBOK6PC")).findFirst().orElseThrow();
    lines.add(replace(nabbo, 14, "J04R  ", 30, "H1   K6PH", 51, "G04RK6", 79, "PT"));
    lines.add(columns(1, "SUSAP KBOSK6HH1      0S00100100 N42200000W071000000", 124, "00001", 129, "2101"));
    lines.add(columns(1, "SUSAP KBOSK6TG04R1   020731RW04R", 52, "0350N42210000W071010000", 124, "00002",
        129, "2101"));

    Result result = run(text(lines), "-f", "-", "-s", "22", "-c", "Approach", "-i", "KBOS/J04R");

    assertTrue(result.out().contains("011 CF H1     42.333333, -71.000000    crs 35°  dist 5 NM  alt +3000"
        + "  nav G04R 214.7°/11.9 NM @ 42.350000, -71.016667"), result.out());
  }

  @Test
  void leavesUnknownFixesBlankAndOmitsTheColumnWhenNoFixIsKnown() {
    List<String> lines = CIFP_TEXT.lines().toList();
    Result someKnown = run(text(lines.stream().filter(line -> !line.startsWith("SUSAP KBOSK6CNABBO")).toList()),
        "-f", "-", "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");
    Result noneKnown = run(text(lines.stream().filter(line -> !line.startsWith("SUSAP KBOSK6C")).toList()),
        "-f", "-", "-s", "19", "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertTrue(someKnown.out().contains("010 IF GOSHI  42.036414, -71.163094    alt @6000"), someKnown.out()),
        () -> assertTrue(someKnown.out().contains("011 CF NABBO" + " ".repeat(27) + "crs 35°"), someKnown.out()),
        () -> assertTrue(noneKnown.out().contains("010 IF GOSHI  alt @6000  spd -210 kt"), noneKnown.out())
    );
  }

  @Test
  void showsAirwayFixesAndRecommendedNavaidsWithCoordinates() {
    // Synthetic airway legs after the fixture's BOS VOR, as sorted files list navaids before airways. The second leg's
    // fix is not in the input; its recommended navaid has no section on an airway leg, so it is found by identifier
    // and region.
    List<String> lines = new ArrayList<>(CIFP_TEXT.lines().toList());
    lines.add(columns(1, "SUSAER", 14, "V999", 26, "0010", 30, "BOS  K6D ", 39, "0", 45, "O", 46, "L",
        71, "1200", 75, "0150", 84, "03000", 124, "00001", 129, "2101"));
    lines.add(columns(1, "SUSAER", 14, "V999", 26, "0020", 30, "ZZZZZK6EA", 39, "0", 45, "O", 46, "L",
        51, "BOS K6", 63, "2000", 67, "0150", 84, "03000", 124, "00002", 129, "2101"));

    Result result = run(text(lines), "-f", "-", "-s", "19", "-c", "Airway", "-i", "V999");

    assertEquals("""
        V999 — 2 fixes in USA
          Route type: O | Level: L
            0010 BOS   K6  42.357450, -70.989547    crs 120°  dist 15 NM  min 3000 ft
            0020 ZZZZZ K6                           min 3000 ft  nav BOS 200°/15 NM @ 42.357450, -70.989547
        """, result.out().replace("\r\n", "\n"));
  }

  @Test
  void splitsSameNameAirwaysAtTheEndOfContinuousRoute(@TempDir Path temp) throws IOException {
    byte[] input = text(List.of(
        columns(1, "SUSAER", 14, "J6", 26, "0010", 30, "FIRSTK4EA", 39, "0", 40, "E   "),
        columns(1, "SUSAER", 14, "J6", 26, "0020", 30, "CROSSK2EA", 39, "0", 40, "V C "),
        columns(1, "SUSAER", 14, "J6", 26, "0030", 30, "END  K2EA", 39, "0", 40, " E  "),
        columns(1, "SUSAER", 14, "J6", 26, "0040", 30, "NEXT K6EA", 39, "0"),
        columns(1, "SUSAER", 14, "J6", 26, "0050", 30, "LAST K6D ", 39, "0", 40, "VEC "),
        columns(1, "SUSAER", 14, "J6", 26, "0060", 30, "FINALK6EA", 39, "0")));
    Path file = Files.write(temp.resolve("airways.dat"), input);

    Result fromInput = run(input, "-f", "-", "-s", "19", "-c", "Airway", "-i", "J6");
    Result fromFile = run(new byte[0], "-f", file.toString(), "-s", "22", "-c", "Airway", "-i", "J6");

    assertAll(
        () -> assertEquals(List.of(
            "J6 — 3 fixes in USA", "    0010 FIRST K4", "    0020 CROSS K2", "    0030 END   K2",
            "", "J6 — 2 fixes in USA", "    0040 NEXT  K6", "    0050 LAST  K6",
            "", "J6 — 1 fix in USA", "    0060 FINAL K6"), fromInput.out().lines().toList()),
        () -> assertEquals(fromInput, fromFile)
    );
  }

  @Test
  void reportsUnknownClassesAndVersionsAsUsageErrors() {
    Result unknownClass = run(CIFP, "-f", "-", "-c", "Bogus");
    Result unknownVersion = run(CIFP, "-f", "-", "-c", "Airport", "-s", "V99");
    Result missing = run(CIFP, "-f", "-", "-c", "Airport", "-i", "KXXX");

    assertAll(
        () -> assertEquals(2, unknownClass.status()),
        () -> assertTrue(unknownClass.err().contains("choose from Airport, Runway"), unknownClass.err()),
        () -> assertEquals(2, unknownVersion.status()),
        () -> assertTrue(unknownVersion.err().contains("V18, V18_NAV"), unknownVersion.err()),
        () -> assertEquals(0, missing.status()),
        () -> assertEquals("", missing.out()),
        () -> assertTrue(
            missing.err().contains("no matching Airport records for identifier KXXX in ARINC V22 text"),
            missing.err()
        )
    );
  }

  @Test
  void listsTextClassesForTheChosenVersion() {
    Result result = run(new byte[0], "--list-records", "-s", "V18");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().contains("Text (V18): Airport, Runway"), result.out()),
        () -> assertTrue(result.out().contains("HoldingPattern, ControlledAirspace, RestrictiveAirspace, FirUir"),
            result.out()),
        () -> assertTrue(result.out().contains("LocalizerGlideSlope"), result.out())
    );
  }

  /**
   * The KBOS class B surface area and a shelf, each a circle about the airport, before the CIFP lines so that the
   * airport defining their center follows them.
   */
  private static final List<String> CLASS_B = List.of(
      columns(1, "SUSAUCK6TKBOS PAB", 20, "A", 21, "0010", 25, "1", 26, "B", 27, "C", 31, "CE",
          52, "N42212680W070592240", 71, "0080", 82, "GND  A07000M", 94, "BOSTON AREA A", 124, "00001", 129, "2101"),
      columns(1, "SUSAUCK6TKBOS PAB", 20, "B", 21, "0020", 25, "1", 26, "B", 31, "CE",
          52, "N42212680W070592240", 71, "0105", 82, "02000M07000M", 94, "BOSTON AREA B", 124, "00002", 129, "2101")
  );

  @Test
  void showsControlledAirspacesWithTheirCenterAndBoundary(@TempDir Path temp) throws IOException {
    List<String> lines = new ArrayList<>(CLASS_B);
    lines.addAll(CIFP_TEXT.lines().toList());
    Result result = run(text(lines), "-f", "-", "-s", "19", "-c", "ControlledAirspace", "-i", "kbos");
    Path file = Files.write(temp.resolve("airspace.dat"), text(lines));
    Result fromFile = run(new byte[0], "-f", file.toString(), "-s", "19", "-c", "ControlledAirspace", "-i", "KBOS");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertEquals("""
            KBOS (A) — BOSTON AREA A
              Type: T (Class B) | Class: B | ICAO region: K6 | Level: all altitudes | Time code: C
              Center: KBOS @ 42.362944, -71.006389
              Altitude: GND to 7000 ft MSL
              Segments (1):
                0010 CE circle  center 42.357444, -70.989556  radius 8 NM

            KBOS (B) — BOSTON AREA B
              Type: T (Class B) | Class: B | ICAO region: K6 | Level: all altitudes
              Center: KBOS @ 42.362944, -71.006389
              Altitude: 2000 ft MSL to 7000 ft MSL
              Segments (1):
                0020 CE circle  center 42.357444, -70.989556  radius 10.5 NM
            """, result.out().replace("\r\n", "\n")),
        () -> assertEquals(result.out(), fromFile.out(), "a file is indexed in a first pass instead")
    );
  }

  @Test
  void showsAControlledAirspaceWhoseCenterIsMissing() {
    Result result = run(text(CLASS_B), "-f", "-", "-s", "19", "-c", "ControlledAirspace", "-n", "1");

    assertTrue(result.out().contains("\n  Center: KBOS\n"), result.out());
  }

  private static final List<String> RESTRICTED = List.of(
      columns(1, "SUSAURK2R2508", 20, "A", 21, "0010", 25, "1", 26, "B", 27, "C", 31, "G ",
          33, "N35000000W117000000", 82, "GND  M18000M", 94, "R-2508 COMPLEX", 124, "00003", 129, "2101"),
      columns(1, "SUSAURK2R2508", 20, "A", 21, "0020", 25, "1", 26, "B", 31, "R ", 33, "N35060000W117000000",
          52, "N35030000W117000000", 71, "0030", 75, "0900", 124, "00004", 129, "2101"),
      columns(1, "SUSAURK2R2508", 20, "A", 21, "0030", 25, "1", 26, "B", 31, "GE", 33, "N35000000W116500000",
          82, "GND  MUNLTD ", 124, "00005", 129, "2101"),
      columns(1, "SUSAURK2M4807", 20, "A", 21, "0010", 25, "1", 26, "B", 31, "CE", 52, "N36000000W116000000",
          71, "0050", 82, "FL180 FL600 ", 94, "MOA 4807", 124, "00006", 129, "2101")
  );

  @Test
  void showsRestrictiveAirspacesWithTheirBoundary() {
    Result result = run(text(RESTRICTED), "-f", "-", "-s", "19", "-c", "RestrictiveAirspace", "-i", "2508");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertEquals("""
            2508 (A) — R-2508 COMPLEX
              Type: R (restricted area) | ICAO region: K2 | Level: all altitudes | Time code: C
              Altitude: GND to 18000 ft MSL
              Segments (3):
                0010 G  great circle  35.000000, -117.000000 → 35.100000, -117.000000
                0020 R  clockwise arc  35.100000, -117.000000 → 35.000000, -116.833333  center 35.050000, -117.000000  radius 3 NM  bearing 90°
                0030 GE great circle  35.000000, -116.833333 → 35.000000, -117.000000  alt GND to UNLTD
            """, result.out().replace("\r\n", "\n"))
    );
  }

  @Test
  void matchesRestrictiveAirspacesWithTheirType() {
    for (String identifier : List.of("R2508", "r-2508", "2508")) {
      Result result = run(text(RESTRICTED), "-f", "-", "-s", "19", "-c", "RestrictiveAirspace", "-i", identifier);
      assertTrue(result.out().startsWith("2508 (A) — R-2508 COMPLEX\n"), identifier + ": " + result.out());
    }
    Result moa = run(text(RESTRICTED), "-f", "-", "-s", "19", "-c", "RestrictiveAirspace", "-i", "M4807");
    assertTrue(moa.out().contains("Type: M (MOA)")
        && moa.out().contains("Altitude: FL180 to FL600"), moa.out());
  }

  @Test
  void showsFirUirBoundariesWithEachDescriptionClosed() {
    List<String> lines = List.of(
        columns(1, "SUSAUFKZBWKZBWB", 16, "0010", 20, "1", 21, "KZNY", 29, "11", 31, "Y", 33, "G ",
            35, "N42000000W070000000", 81, "FL180GND  UNLTD", 99, "BOSTON", 124, "00006", 129, "2101"),
        columns(1, "SUSAUFKZBWKZBWB", 16, "0020", 20, "1", 21, "CZQM", 33, "H ", 35, "N44000000W068000000",
            124, "00007", 129, "2101"),
        columns(1, "SUSAUFKZBWKZBWB", 16, "0030", 20, "1", 33, "GE", 35, "N43000000W071000000", 124, "00008",
            129, "2101"),
        columns(1, "SUSAUFKZBWKZBWB", 16, "0040", 20, "1", 33, "G ", 35, "N41000000W069000000", 124, "00009",
            129, "2101"),
        columns(1, "SUSAUFKZBWKZBWB", 16, "0050", 20, "1", 33, "GE", 35, "N41100000W069100000", 124, "00010",
            129, "2101")
    );

    Result result = run(text(lines), "-f", "-", "-s", "19", "-c", "FirUir", "-i", "KZBW");

    assertEquals("""
        KZBW — BOSTON
          Type: B (FIR/UIR) | Address: KZBW | Entry report: yes | Reporting units: speed 1, altitude 1
          FIR upper limit: FL180 | UIR: GND to UNLTD
          Segments (5):
            0010 G  great circle  42.000000, -70.000000 → 44.000000, -68.000000  adjacent FIR KZNY
            0020 H  rhumb line  44.000000, -68.000000 → 43.000000, -71.000000  adjacent FIR CZQM
            0030 GE great circle  43.000000, -71.000000 → 42.000000, -70.000000
            0040 G  great circle  41.000000, -69.000000 → 41.166667, -69.166667
            0050 GE great circle  41.166667, -69.166667 → 41.000000, -69.000000
        """, result.out().replace("\r\n", "\n"));
  }

  private static byte[] resource(String name) {
    try (InputStream input = ArincTextCliTest.class.getResourceAsStream(name)) {
      return input.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Builds a 132-column ARINC 424 line from 1-based column positions and values.
   */
  private static String columns(Object... positionsAndValues) {
    char[] line = " ".repeat(132).toCharArray();
    for (int i = 0; i < positionsAndValues.length; i += 2) {
      String value = (String) positionsAndValues[i + 1];
      value.getChars(0, value.length(), line, (Integer) positionsAndValues[i] - 1);
    }
    return new String(line);
  }

  /**
   * Replaces text in an ARINC 424 line at 1-based column positions.
   */
  private static String replace(String line, Object... positionsAndValues) {
    char[] chars = line.toCharArray();
    for (int i = 0; i < positionsAndValues.length; i += 2) {
      String value = (String) positionsAndValues[i + 1];
      value.getChars(0, value.length(), chars, (Integer) positionsAndValues[i] - 1);
    }
    return new String(chars);
  }

  private static byte[] text(List<String> lines) {
    return (String.join("\n", lines) + "\n").getBytes(StandardCharsets.ISO_8859_1);
  }

  private static byte[] gzip(byte[] bytes) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
      gzip.write(bytes);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }

    return out.toByteArray();
  }

  private static Result run(byte[] input, String... arguments) {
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
  }
}
