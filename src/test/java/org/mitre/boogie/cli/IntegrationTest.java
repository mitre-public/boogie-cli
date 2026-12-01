package org.mitre.boogie.cli;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mitre.tdp.boogie.arinc.ArincRecord;
import org.mitre.tdp.boogie.arinc.ArincVersion;
import org.mitre.tdp.boogie.dafif.DafifRecordType;

/**
 * Integration tests over complete real data sets, run with {@code ./gradlew integration}. They read the files the smoke
 * tests use (see {@code .github/scripts/fetch-smoke-data.sh}) and are skipped when a file is absent, unless
 * {@code SMOKE_REQUIRE_PRIVATE=1}, as in CI with access to {@code mitre-tdp/boogie-test}.
 * <p>
 * Where the smoke tests check that the installed command prints known lines, these check whole files: that every leg's
 * fix and recommended navaid is found, that each view reads the whole input without error, and that a file read in two
 * passes prints exactly what standard input prints in one.
 */
@Tag("INTEGRATION")
class IntegrationTest {

  private static final Path DATA = Path.of(System.getProperty("boogie.smokeData", "build/smoke-data"));

  private static final Path PRIVATE = DATA.resolve("boogie-test");

  private static final Path CIFP = DATA.resolve("cifp-2101.dat.gz");

  private static final Path XML = DATA.resolve("gibberish-sample.xml");

  private static final Path LIDO_WORLD = PRIVATE.resolve("A424-22std.dat.gz");

  private static final Path LIDO_US = PRIVATE.resolve("LidoMIT-2312-US.gz");

  private static final Path DAFIF = PRIVATE.resolve("DAFIF8_1_2601.zip");

  @Test
  void cifpResolvesEveryProcedureFixAndNavaid() throws IOException {
    Tally procedures = text(require(CIFP), ArincVersion.V19, "Procedure");

    assertAll(
        () -> assertTrue(procedures.legs > 190_000, procedures.toString()),
        () -> assertEquals(Map.of(), procedures.unresolvedFixes, procedures.toString()),
        () -> assertEquals(Map.of(), procedures.unresolvedNavaids, procedures.toString())
    );
  }

  @Test
  void lidoWorldFileResolvesEveryProcedureAndAirwayFixAndNavaid() throws IOException {
    Tally procedures = text(require(LIDO_WORLD), ArincVersion.V22, "Procedure");
    Tally airways = text(LIDO_WORLD, ArincVersion.V22, "Airway");

    assertAll(
        () -> assertTrue(procedures.legs > 850_000, procedures.toString()),
        () -> assertEquals(Map.of(), procedures.unresolvedFixes, procedures.toString()),
        () -> assertEquals(Map.of(), procedures.unresolvedNavaids, procedures.toString()),
        () -> assertTrue(airways.legs > 100_000, airways.toString()),
        () -> assertTrue(airways.navaids > 0, "some airway legs name a recommended navaid: " + airways),
        () -> assertEquals(Map.of(), airways.unresolvedFixes, airways.toString()),
        () -> assertEquals(Map.of(), airways.unresolvedNavaids, airways.toString())
    );
  }

  /**
   * The US extract lacks the Canadian, Mexican, Cuban and Bahamian records that some border and coastal procedures use,
   * so only those are unresolved.
   */
  @Test
  void lidoUsExtractMissesOnlyRecordsOutsideTheExtract() throws IOException {
    Tally procedures = text(require(LIDO_US), ArincVersion.V22, "Procedure");
    Set<String> foreign = Set.of("CY", "MM", "MU", "MY");

    assertAll(
        () -> assertTrue(procedures.legs > 200_000, procedures.toString()),
        () -> assertTrue(foreign.containsAll(procedures.unresolvedFixes.keySet()), procedures.toString()),
        () -> assertTrue(foreign.containsAll(procedures.unresolvedNavaids.keySet()), procedures.toString())
    );
  }

  @Test
  void dafifReleaseHasCoordinatesForEveryLegAndSegment() throws IOException {
    try (DafifSource source = DafifSource.zip(require(DAFIF))) {
      int[] legs = new int[3];
      DafifReader.read(source, DafifReader.select("Procedure"), null, record -> {
        for (DafifReader.Row leg : record.members()) {
          legs[0]++;
          if (!leg.get("termSegWaypointIdentifier").isEmpty() && leg.get("waypointDegreesLatitude").isEmpty()) {
            legs[1]++;
          }
          if (!leg.get("navaid1Identifier").isEmpty() && leg.get("navaid1DegreesLatitude").isEmpty()) {
            legs[2]++;
          }
        }
        return true;
      });
      int[] segments = new int[2];
      DafifReader.read(source, DafifReader.select("Airway"), null, record -> {
        for (DafifReader.Row segment : record.members()) {
          segments[0]++;
          if (segment.get("waypoint1DegreesLatitude").isEmpty() || segment.get("waypoint2DegreesLatitude").isEmpty()) {
            segments[1]++;
          }
        }
        return true;
      });

      assertAll(
          () -> assertEquals(DafifSource.FILES.size(), source.locations().size(), source.locations().toString()),
          () -> assertTrue(source.locations().values().stream().allMatch(path -> path.startsWith("DAFIF8_1/DAFIFT/")),
              source.locations().toString()),
          () -> assertTrue(legs[0] > 340_000, "procedure legs: " + legs[0]),
          () -> assertEquals(0, legs[1], "legs without fix coordinates"),
          () -> assertEquals(0, legs[2], "legs without navaid coordinates"),
          () -> assertTrue(segments[0] > 150_000, "airway segments: " + segments[0]),
          () -> assertEquals(0, segments[1], "airway segments without coordinates at both ends")
      );
    }
  }

  @Test
  void everyDafifClassReadsTheWholeRelease() throws IOException {
    try (DafifSource source = DafifSource.zip(require(DAFIF))) {
      Map<String, Integer> counts = new TreeMap<>();
      for (String name : DafifReader.classes()) {
        DafifReader.Selection selection = DafifReader.select(name);
        int[] count = {0};
        DafifReader.read(source, selection, null, record -> {
          DafifSummary.format(record);
          count[0]++;
          return true;
        });
        counts.put(name, count[0]);
      }

      assertTrue(counts.values().stream().allMatch(count -> count > 0), "every class has records: " + counts);
    }
  }

  @Test
  void everyTextClassReadsTheWholeCifp() throws IOException {
    Map<String, Integer> counts = new TreeMap<>();
    for (String name : ArincTextReader.classes(ArincVersion.V19)) {
      ArincTextReader.Selection selection = ArincTextReader.select(ArincVersion.V19, name);
      int[] count = {0};
      try (InputStream input = open(require(CIFP))) {
        ArincTextReader.read(input, () -> open(CIFP), ArincVersion.V19, selection, null, record -> {
          ArincTextSummary.format(record);
          count[0]++;
          return true;
        });
      }
      counts.put(name, count[0]);
    }

    assertAll(
        () -> assertTrue(counts.get("Airport") > 10_000, counts.toString()),
        () -> assertTrue(counts.get("Runway") > 10_000, counts.toString()),
        () -> assertTrue(counts.get("Procedure") > 10_000, counts.toString()),
        () -> assertTrue(counts.get("Waypoint") > 50_000, counts.toString())
    );
  }

  /**
   * A file is indexed for fixes in a first pass; standard input holds groups until their fixes have been read. Both
   * must print the same thing, in the same order.
   */
  @Test
  void filesAndStandardInputPrintTheSame() {
    require(CIFP);
    require(XML);

    assertAll(
        () -> assertEquals(digest(null, "-f", CIFP.toString(), "-s", "19", "-c", "Procedure"),
            digest(CIFP, "-f", "-", "-s", "19", "-c", "Procedure")),
        () -> assertEquals(digest(null, "-f", XML.toString(), "-c", "Procedure"),
            digest(XML, "-f", "-", "-c", "Procedure")),
        () -> assertEquals(digest(null, "-f", XML.toString(), "-c", "Airway"),
            digest(XML, "-f", "-", "-c", "Airway"))
    );
  }

  /**
   * Counts the legs of every airway or procedure in a text file, and the fixes and navaids they name that were not found,
   * by ICAO region.
   */
  private static Tally text(Path file, ArincVersion version, String name) throws IOException {
    Tally tally = new Tally();
    try (InputStream input = open(file)) {
      ArincTextReader.read(input, () -> open(file), version, ArincTextReader.select(version, name), null, record -> {
        tally.add(record);
        return true;
      });
    }
    return tally;
  }

  private static InputStream open(Path file) throws IOException {
    return BoogieCli.decompress(new BufferedInputStream(Files.newInputStream(file)));
  }

  /**
   * Returns a digest of what {@code boogie} prints, reading {@code stdin} as standard input when it is not null.
   */
  private static String digest(Path stdin, String... arguments) throws IOException, NoSuchAlgorithmException {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    try (InputStream input = stdin == null ? InputStream.nullInputStream() : Files.newInputStream(stdin);
        PrintStream out = new PrintStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest), false,
            StandardCharsets.UTF_8)) {
      int status = BoogieCli.run(arguments, input, out, new PrintStream(OutputStream.nullOutputStream()));
      assertEquals(0, status, String.join(" ", arguments));
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  /**
   * Returns the file, or skips the test if it is absent; under {@code SMOKE_REQUIRE_PRIVATE=1}, a missing
   * {@code boogie-test} file fails it instead.
   */
  private static Path require(Path file) {
    if (!Files.exists(file)) {
      if ("1".equals(System.getenv("SMOKE_REQUIRE_PRIVATE")) && file.startsWith(PRIVATE)) {
        fail("missing " + file);
      }
      Assumptions.abort("missing " + file + "; run ./gradlew fetchSmokeData");
    }
    return file;
  }

  private static final class Tally {

    private int legs;
    private int fixes;
    private int navaids;
    private final Map<String, Set<String>> unresolvedFixes = new TreeMap<>();
    private final Map<String, Set<String>> unresolvedNavaids = new TreeMap<>();

    void add(ArincTextReader.TextRecord record) {
      List<ArincRecord> members = record.members();
      for (int i = 0; i < members.size(); i++) {
        ArincRecord leg = members.get(i);
        legs++;
        String fix = ArincTextReader.raw(leg, "fixIdentifier");
        if (!fix.isEmpty()) {
          fixes++;
          if (record.locations().get(i).isEmpty()) {
            unresolvedFixes.computeIfAbsent(ArincTextReader.raw(leg, "fixIcaoRegion"), k -> new TreeSet<>()).add(fix);
          }
        }
        String navaid = ArincTextReader.raw(leg, "recommendedNavaidIdentifier");
        if (!navaid.isEmpty()) {
          navaids++;
          if (record.navaidLocations().get(i).isEmpty()) {
            unresolvedNavaids.computeIfAbsent(ArincTextReader.raw(leg, "recommendedNavaidIcaoRegion"),
                k -> new TreeSet<>()).add(navaid);
          }
        }
      }
    }

    @Override
    public String toString() {
      List<String> parts = new ArrayList<>();
      parts.add(legs + " legs naming " + fixes + " fixes and " + navaids + " navaids");
      parts.add("unresolved fixes by region: " + abbreviated(unresolvedFixes));
      parts.add("unresolved navaids by region: " + abbreviated(unresolvedNavaids));
      return String.join("; ", parts);
    }

    private static String abbreviated(Map<String, Set<String>> byRegion) {
      List<String> regions = new ArrayList<>();
      byRegion.forEach((region, identifiers) -> regions.add(region + "=" + identifiers.size()
          + identifiers.stream().limit(5).toList()));
      return regions.toString();
    }
  }
}
