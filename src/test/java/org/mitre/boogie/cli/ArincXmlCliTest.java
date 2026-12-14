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
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ARINC 424 XML input, using KBOS and its referenced records converted from the FAA CIFP 2101 cycle. The text fixture holds
 * the same cycle's fixed-width KBOS lines, so shared records must print identically in both formats.
 */
class ArincXmlCliTest {

  private static final byte[] XML = resource("/kbos-cifp-2101.xml");

  private static final byte[] TEXT = resource("/kbos-cifp-2101.dat");

  @Test
  void summarizesAnAirportWithItsRunwaysAndProcedures() {
    Result result = run(XML, "-f", "-", "-c", "Airport", "-i", "bos");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().startsWith("KBOS — GENERAL EDWARD LAWRENCE LOGAN"), result.out()),
        () -> assertTrue(result.out().contains("ICAO region: K6 | IATA: BOS | Magnetic variation: 15° W"
            + " | Longest runway: 10000 ft | Transition altitude: 18000 ft"), result.out()),
        () -> assertTrue(result.out().contains("Runways: RW04L, RW04R, RW09, RW14,"), result.out()),
        () -> assertTrue(result.out().contains("SIDs (9): BLZZR4, BRUWN5,"), result.out()),
        () -> assertTrue(result.out().contains("STARs (6): GDM4,"), result.out()),
        () -> assertTrue(result.out().contains("Approaches (17): I04R,"), result.out()),
        () -> assertEquals("", result.err())
    );
  }

  @Test
  void qualifiesNestedRecordsWithTheirAirport() {
    Result runways = run(XML, "-f", "-", "-c", "Runway", "-i", "KBOS");
    Result runway = run(XML, "-f", "-", "-c", "Runway", "-i", "kbos/rw04r");

    assertAll(
        () -> assertEquals(12, headings(runways).size(), runways.out()),
        () -> assertEquals(List.of("KBOS RW04R"), headings(runway), runway.out()),
        () -> assertTrue(runway.out().contains("Length: 10006 ft | Width: 150 ft | Magnetic bearing: 35°"
            + " | Displaced threshold: 1155 ft | TCH: 51 ft"), runway.out())
    );
  }

  @Test
  void showsProcedureLegsBySection() {
    Result result = run(XML, "-f", "-", "-c", "Approach", "-i", "KBOS/I04R");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertTrue(result.out().startsWith("KBOS I04R — Approach (8 legs)"), result.out()),
        () -> assertTrue(result.out().lines().anyMatch("  Approach type: Ils"::equals), result.out()),
        () -> assertTrue(result.out().contains(
            "  Final approach (glide slope intercept 1700 ft) | MSA center: BOS" + System.lineSeparator()), result.out()),
        () -> assertFalse(result.out().contains("center BOS"), result.out()),
        () -> assertTrue(result.out().lines().anyMatch("  Transition GOSHI"::equals), result.out()),
        () -> assertTrue(result.out().contains("Final approach (glide slope intercept 1700 ft)"), result.out()),
        () -> assertTrue(result.out().contains("030 CF RW04R  42.354042, -71.010353    crs 35°  dist 5.1 NM  alt @69  vpa -3°"
            + "  nav IBOS 214.7°/1.8 NM @ 42.382214, -70.996719"), result.out()),
        () -> assertTrue(result.out().contains("Missed approach"), result.out()),
        () -> assertTrue(result.out().contains("050 HM WAXEN  42.584561, -70.912969    turn L  crs 210°  time 1 min"
            + "  alt +3000"), result.out())
    );
  }

  @Test
  void formatsFlightLevelsAndAltitudeWindows() {
    Result result = run(XML, "-f", "-", "-c", "Star", "-i", "KBOS/JFUND2");

    assertAll(
        () -> assertTrue(result.out().contains("030 TF MNSTA  42.684258, -72.630192    alt +FL240"), result.out()),
        () -> assertTrue(result.out().contains("020 TF AUTUM  42.550325, -71.592322    alt +11000/-12000  spd @270 kt"), result.out()),
        () -> assertTrue(result.out().lines().anyMatch("  Runway transition RW04B"::equals), result.out())
    );
  }

  @Test
  void selectsProceduresOfEveryKindAndWaypointsOfEveryArea() {
    Result procedures = run(XML, "-f", "-", "-c", "Procedure", "-i", "KBOS");
    Result terminal = run(XML, "-f", "-", "-c", "Waypoint", "-i", "KBOS");
    Result goshi = run(XML, "-f", "-", "-c", "Waypoint", "-i", "GOSHI");
    Result enroute = run(XML, "-f", "-", "-c", "Waypoint", "-i", "AJJAY");

    assertAll(
        () -> assertEquals(9 + 6 + 17, headings(procedures).size(), procedures.out()),
        () -> assertEquals(150, headings(terminal).size(), terminal.out()),
        () -> assertTrue(goshi.out().contains("Area: terminal KBOS | Usage: terminal"), goshi.out()),
        () -> assertEquals(List.of("AJJAY"), headings(enroute), "A name repeating the identifier is not shown."),
        () -> assertTrue(enroute.out().contains("Area: enroute | Usage: high"), enroute.out())
    );
  }

  @Test
  void distinguishesCollocatedNavaidsByType() {
    Result result = run(XML, "-f", "-", "-c", "VhfNavaid", "-i", "ALB");

    assertAll(
        () -> assertEquals(2, headings(result).size(), result.out()),
        () -> assertTrue(result.out().contains("Frequency: 115.30 MHz | Type: Vor"), result.out()),
        () -> assertTrue(result.out().contains("Frequency: 115.30 MHz | Type: Tacan"), result.out())
    );
  }

  @Test
  void printsSharedRecordsIdenticallyInBothFormats() {
    Result xmlRunway = run(XML, "-f", "-", "-c", "Runway", "-i", "KBOS/RW04R");
    Result textRunway = run(TEXT, "-f", "-", "-s", "V19", "-c", "Runway", "-i", "KBOS/RW04R");
    Result xmlApproach = run(XML, "-f", "-", "-c", "Approach", "-i", "KBOS/I04R");
    Result textApproach = run(TEXT, "-f", "-", "-s", "V19", "-c", "Approach", "-i", "KBOS/I04R");

    // The text fixture is ARINC 424-19; parsed as V22 it would lose the runway TCH and the J altitude descriptor.
    // It holds four I04R legs. The XML moves the glide slope intercept from the leg's J altitude
    // descriptor to its final approach section, so that leg is the one expected difference.
    List<String> textLegs = textApproach.out().lines()
        .filter(line -> line.matches(" {4}\\d{3} .*") && !line.contains("alt J"))
        .toList();

    assertAll(
        () -> assertEquals(3, textLegs.size(), textApproach.out()),
        () -> assertTrue(xmlApproach.out().lines().toList().containsAll(textLegs),
            () -> "XML:\n" + xmlApproach.out() + "\nText:\n" + textApproach.out()),
        () -> assertEquals(textRunway.out().lines().limit(3).toList(), xmlRunway.out().lines().toList())
    );
  }

  @Test
  void showsAirwayFixCoordinatesDefinedLaterInTheDocument(@TempDir Path temp) throws IOException {
    String xml = """
        <AeroPublication>
          <enrouteAirways>
            <airway referenceId="j1"><identifier>J1</identifier>
              <airwayLeg><sequenceNumber>10</sequenceNumber><fixIdent>ALPHA</fixIdent><fixRef>w1</fixRef></airwayLeg>
              <airwayLeg><sequenceNumber>20</sequenceNumber><fixIdent>BRAVO</fixIdent><fixRef>w2</fixRef></airwayLeg>
              <airwayLeg><sequenceNumber>30</sequenceNumber><fixIdent>CHARL</fixIdent><fixRef>missing</fixRef></airwayLeg>
            </airway>
            <airway referenceId="j2"><identifier>J2</identifier>
              <airwayLeg><sequenceNumber>10</sequenceNumber><fixIdent>DELTA</fixIdent><fixRef>missing</fixRef></airwayLeg>
            </airway>
          </enrouteAirways>
          <waypoints>
            <waypoint referenceId="w1"><identifier>ALPHA</identifier>
              <location>
                <latitude><deg>40</deg><min>30</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>75</deg><min>15</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </location>
            </waypoint>
            <waypoint referenceId="w2"><identifier>BRAVO</identifier>
              <location>
                <latitude><deg>41</deg><min>0</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>74</deg><min>0</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </location>
            </waypoint>
          </waypoints>
        </AeroPublication>
        """;
    Result j1 = run(xml.getBytes(StandardCharsets.UTF_8), "-f", "-", "-c", "Airway", "-i", "J1");
    Result j2 = run(xml.getBytes(StandardCharsets.UTF_8), "-f", "-", "-c", "Airway", "-i", "J2");
    Result limited = run(xml.getBytes(StandardCharsets.UTF_8), "-f", "-", "-c", "Airway", "-n", "1");
    Path file = Files.writeString(temp.resolve("airways.xml"), xml);
    Result fromFile = run(new byte[0], "-f", file.toString(), "-c", "Airway", "-i", "J1");

    assertAll(
        () -> assertEquals("""
            J1 — 3 fixes
                0010 ALPHA  40.500000, -75.250000
                0020 BRAVO  41.000000, -74.000000
                0030 CHARL
            """, j1.out().replace("\r\n", "\n")),
        () -> assertEquals("J2 — 1 fix\n    0010 DELTA\n", j2.out().replace("\r\n", "\n")),
        () -> assertEquals(List.of("J1 — 3 fixes"), headings(limited), limited.out()),
        () -> assertEquals(j1.out(), fromFile.out(), "a file is indexed in a first pass instead")
    );
  }

  @Test
  void showsEachTransitionsAircraft() {
    String xml = """
        <AeroPublication>
          <airports>
            <airport referenceId="a1"><identifier>KXYZ</identifier>
              <approach referenceId="p1"><identifier>R09</identifier>
                <approachTransition><identifier>ALPHA</identifier>
                  <procedureDesignAircraftCategory>
                    <isCategoryA>true</isCategoryA><isCategoryB>true</isCategoryB><isCategoryC>false</isCategoryC>
                    <isCategoryHelicopter>false</isCategoryHelicopter>
                  </procedureDesignAircraftCategory>
                  <procedureDesignAircraftType><isTypeJet>true</isTypeJet><isTypeProp>false</isTypeProp></procedureDesignAircraftType>
                  <procedureLeg><sequenceNumber>10</sequenceNumber><fixIdent>ALPHA</fixIdent><fixRef>w1</fixRef>
                    <pathAndTermination>IF</pathAndTermination></procedureLeg>
                </approachTransition>
                <finalApproach><identifier>R09</identifier>
                  <procedureDesignAircraftCategory><isCategoryHelicopter>true</isCategoryHelicopter></procedureDesignAircraftCategory>
                  <procedureLeg><sequenceNumber>10</sequenceNumber><fixIdent>BRAVO</fixIdent><fixRef>w2</fixRef>
                    <pathAndTermination>IF</pathAndTermination></procedureLeg>
                </finalApproach>
              </approach>
            </airport>
          </airports>
        </AeroPublication>
        """;
    Result result = run(xml.getBytes(StandardCharsets.UTF_8), "-f", "-", "-c", "Approach", "-i", "KXYZ/R09");

    assertEquals("""
        KXYZ R09 — Approach (2 legs)
          Transition ALPHA | Aircraft: categories A, B; jets
            010 IF ALPHA
          Final approach R09 | Aircraft: helicopters
            010 IF BRAVO
        """, result.out().replace("\r\n", "\n"));
  }

  @Test
  void showsEachTransitionsTerminalArrivalArea(@TempDir Path temp) throws IOException {
    // The TAA follows the approach that refers to it; the final approach refers to one that is not in the input.
    String xml = """
        <AeroPublication>
          <airports>
            <airport referenceId="a1"><identifier>KXYZ</identifier>
              <approach referenceId="p1"><identifier>R09</identifier>
                <approachTransition><identifier>ALPHA</identifier>
                  <procedureDesignAircraftCategory>
                    <isCategoryA>true</isCategoryA><isCategoryB>true</isCategoryB><isCategoryC>false</isCategoryC>
                    <isCategoryHelicopter>false</isCategoryHelicopter>
                  </procedureDesignAircraftCategory>
                  <procedureDesignAircraftType><isTypeJet>true</isTypeJet><isTypeProp>false</isTypeProp></procedureDesignAircraftType>
                  <taaRef>t1</taaRef>
                  <procedureLeg><sequenceNumber>10</sequenceNumber><fixIdent>ALPHA</fixIdent><fixRef>w1</fixRef>
                    <pathAndTermination>IF</pathAndTermination></procedureLeg>
                </approachTransition>
                <finalApproach><identifier>R09</identifier>
                  <procedureDesignAircraftCategory><isCategoryHelicopter>true</isCategoryHelicopter></procedureDesignAircraftCategory>
                  <taaRef>gone</taaRef>
                  <procedureLeg><sequenceNumber>10</sequenceNumber><fixIdent>BRAVO</fixIdent><fixRef>w2</fixRef>
                    <pathAndTermination>IF</pathAndTermination></procedureLeg>
                </finalApproach>
              </approach>
              <taa referenceId="t1">
                <magneticTrueIndicator>Magnetic</magneticTrueIndicator>
                <taaFixPositionIndicator>LeftBase</taaFixPositionIndicator>
                <sectorTaaDetails><sectorAltitude>4000</sectorAltitude><sectorBearingBegin>120</sectorBearingBegin>
                  <sectorBearingEnd>300</sectorBearingEnd><sectorRadiusStart>0</sectorRadiusStart>
                  <sectorRadiusEnd>30</sectorRadiusEnd><procedureTurn>false</procedureTurn></sectorTaaDetails>
                <sectorTaaDetails><sectorAltitude>6000</sectorAltitude><sectorBearingBegin>300</sectorBearingBegin>
                  <sectorBearingEnd>120</sectorBearingEnd><sectorRadius>30</sectorRadius>
                  <procedureTurn>true</procedureTurn></sectorTaaDetails>
                <taaIafWaypointRef>w1</taaIafWaypointRef>
                <sectorBearingWaypointRef>w2</sectorBearingWaypointRef>
              </taa>
            </airport>
          </airports>
        </AeroPublication>
        """;
    Result result = run(xml.getBytes(StandardCharsets.UTF_8), "-f", "-", "-c", "Approach", "-i", "KXYZ/R09");
    Path file = Files.writeString(temp.resolve("taa.xml"), xml);
    Result fromFile = run(new byte[0], "-f", file.toString(), "-c", "Approach", "-i", "KXYZ/R09");

    assertAll(
        () -> assertEquals("""
            KXYZ R09 — Approach (2 legs)
              Transition ALPHA | Aircraft: categories A, B; jets
                TAA left base | IAF: ALPHA | Bearings from: BRAVO
                  120°–300°  0–30 NM  alt 4000 ft  NoPT
                  300°–120°  30 NM  alt 6000 ft  PT
                010 IF ALPHA
              Final approach R09 | Aircraft: helicopters
                TAA gone (not in the input)
                010 IF BRAVO
            """, result.out().replace("\r\n", "\n")),
        () -> assertEquals(result.out(), fromFile.out(), "a file is indexed in a first pass instead")
    );
  }

  @Test
  void keepsGenericSummariesForOtherElements() {
    Result result = run(XML, "-f", "-", "-c", "Localizer", "-i", "KBOS/IBOS");

    assertAll(
        () -> assertEquals(List.of("KBOS IBOS"), headings(result), result.out()),
        () -> assertTrue(result.out().contains("category=IlsMlsGlsCat3"), result.out()),
        () -> assertFalse(result.err().contains("no matching"), result.err())
    );
  }

  @Test
  void showsControlledAirspacesWithTheirCenterAndBoundary(@TempDir Path temp) throws IOException {
    Result result = run(XML, "-f", "-", "-c", "ControlledAirspace", "-i", "kbos");
    Path file = Files.write(temp.resolve("kbos.xml"), XML);
    Result fromFile = run(new byte[0], "-f", file.toString(), "-c", "controlledAirspace", "-i", "KBOS");
    Result limited = run(XML, "-f", "-", "-c", "ControlledAirspace", "-i", "KBOS", "-n", "1");

    assertAll(
        () -> assertEquals(0, result.status()),
        () -> assertEquals(List.of("KBOS (A) — BOSTON AREA A", "KBOS (B) — BOSTON AREA B", "KBOS (C) — BOSTON AREA C",
            "KBOS (D) — BOSTON AREA D"), headings(result), result.out()),
        () -> assertTrue(result.out().replace("\r\n", "\n").contains("""
            KBOS (A) — BOSTON AREA A
              Type: ClassB (Class B) | Class: B
              Center: KBOS @ 42.362944, -71.006389
              Altitude: GND to 7000 ft MSL
              Segments (1):
                0010 CE circle  center 42.357444, -70.989556  radius 8 NM
            """), result.out()),
        () -> assertTrue(result.out().contains(
            "    0060 RE clockwise arc  42.689750, -70.950111 → 42.142750, -71.332722"
                + "  center 42.357444, -70.989556  radius 20 NM  bearing 5°"), result.out()),
        () -> assertEquals(result.out(), fromFile.out(), "a file is indexed in a first pass instead"),
        () -> assertEquals(List.of("KBOS (A) — BOSTON AREA A"), headings(limited), limited.out())
    );
  }

  private static final String AIRSPACES = """
      <AeroPublication>
        <airspaces>
          <restrictiveAirspace>
            <airspaceName>R-2508 COMPLEX</airspaceName>
            <unitIndicatorLower>Msl</unitIndicatorLower>
            <airspaceSegment>
              <boundaryVia>GreatCircle</boundaryVia><level>AllAlt</level><sequenceNumber>10</sequenceNumber>
              <location>
                <latitude><deg>35</deg><min>0</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>117</deg><min>0</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </location>
            </airspaceSegment>
            <airspaceSegment>
              <arcBearing>90.0</arcBearing><arcDistance>3.0</arcDistance>
              <arcOriginLocation>
                <latitude><deg>35</deg><min>3</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>117</deg><min>0</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </arcOriginLocation>
              <boundaryVia>ClockwiseArc</boundaryVia><sequenceNumber>20</sequenceNumber>
              <location>
                <latitude><deg>35</deg><min>6</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>117</deg><min>0</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </location>
            </airspaceSegment>
            <airspaceSegment>
              <boundaryVia>GreatCircle</boundaryVia><isEndOfDescription>true</isEndOfDescription>
              <sequenceNumber>30</sequenceNumber>
              <location>
                <latitude><deg>35</deg><min>0</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>116</deg><min>50</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </location>
            </airspaceSegment>
            <airspaceAltLimits>
              <upperLimit><altitude>600</altitude><isFlightLevel>true</isFlightLevel></upperLimit>
              <lowerLimit><isGround>true</isGround></lowerLimit>
            </airspaceAltLimits>
            <icaoCode>K2</icaoCode>
            <restrictiveAirspaceDesignation>2508</restrictiveAirspaceDesignation>
            <restrictiveAirspaceType>Restricted</restrictiveAirspaceType>
            <multipleCode>A</multipleCode>
          </restrictiveAirspace>
          <firUir>
            <isEntryReport>true</isEntryReport>
            <firUirAddress>KZBW</firUirAddress>
            <firUirIdentifier>KZBW</firUirIdentifier>
            <firUirIndicator>Combined</firUirIndicator>
            <firUirSegment>
              <boundaryVia>GreatCircle</boundaryVia><sequenceNumber>10</sequenceNumber>
              <location>
                <latitude><deg>42</deg><min>0</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>70</deg><min>0</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </location>
              <adjacentFirIdentifier>KZNY</adjacentFirIdentifier>
            </firUirSegment>
            <firUirSegment>
              <boundaryVia>GreatCircle</boundaryVia><isEndOfDescription>true</isEndOfDescription>
              <sequenceNumber>20</sequenceNumber>
              <location>
                <latitude><deg>44</deg><min>0</min><sec>0</sec><hSec>0</hSec><northSouth>North</northSouth></latitude>
                <longitude><deg>68</deg><min>0</min><sec>0</sec><hSec>0</hSec><eastWest>West</eastWest></longitude>
              </location>
            </firUirSegment>
            <firUirName>BOSTON</firUirName>
            <firAltitudeLimits><upperLimit><altitude>180</altitude><isFlightLevel>true</isFlightLevel></upperLimit></firAltitudeLimits>
            <uirAltitudeLimits>
              <upperLimit><isUnlimited>true</isUnlimited></upperLimit>
              <lowerLimit><altitude>180</altitude><isFlightLevel>true</isFlightLevel></lowerLimit>
            </uirAltitudeLimits>
          </firUir>
        </airspaces>
      </AeroPublication>
      """;

  @Test
  void showsRestrictiveAirspacesAndFirUirsWithTheirBoundary() {
    byte[] xml = AIRSPACES.getBytes(StandardCharsets.UTF_8);
    Result restrictive = run(xml, "-f", "-", "-c", "RestrictiveAirspace", "-i", "R-2508");
    Result firUir = run(xml, "-f", "-", "-c", "FirUir", "-i", "kzbw");

    assertAll(
        () -> assertEquals("""
            2508 (A) — R-2508 COMPLEX
              Type: Restricted (restricted area) | ICAO region: K2 | Level: all altitudes
              Altitude: GND to FL600
              Segments (3):
                0010 G  great circle  35.000000, -117.000000 → 35.100000, -117.000000
                0020 R  clockwise arc  35.100000, -117.000000 → 35.000000, -116.833333  center 35.050000, -117.000000  radius 3 NM  bearing 90°
                0030 GE great circle  35.000000, -116.833333 → 35.000000, -117.000000
            """, restrictive.out().replace("\r\n", "\n")),
        () -> assertEquals("""
            KZBW — BOSTON
              Type: Combined (FIR/UIR) | Address: KZBW | Entry report: yes
              FIR upper limit: FL180 | UIR: FL180 to UNLTD
              Segments (2):
                0010 G  great circle  42.000000, -70.000000 → 44.000000, -68.000000  adjacent FIR KZNY
                0020 GE great circle  44.000000, -68.000000 → 42.000000, -70.000000
            """, firUir.out().replace("\r\n", "\n"))
    );
  }

  private static List<String> headings(Result result) {
    return result.out().lines().filter(line -> !line.isEmpty() && !line.startsWith(" ")).toList();
  }

  private static byte[] resource(String name) {
    try (InputStream input = ArincXmlCliTest.class.getResourceAsStream(name)) {
      return input.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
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
