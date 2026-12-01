package org.mitre.boogie.cli;

import static org.mitre.boogie.cli.ArincTextReader.raw;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.mitre.tdp.boogie.arinc.ArincRecord;
import org.mitre.tdp.boogie.arinc.ArincRecordParser;
import org.mitre.tdp.boogie.arinc.ArincVersion;
import org.mitre.tdp.boogie.arinc.RecordSpec;

/**
 * Coordinates of the fixes that fixed-width ARINC 424 legs refer to, collected while a file is streamed.
 * <p>
 * A leg names its fix by identifier, ICAO region, and section and subsection, e.g. {@code GOSHI K6 PC} for a terminal
 * waypoint, plus its own airport for terminal fixes. Waypoints, VHF navaids, NDBs, runways, airports and heliports are
 * indexed under the same key. A fix not found that way is looked up by identifier and region alone, when that is
 * unambiguous.
 */
final class ArincFixIndex {

  private static final String AMBIGUOUS = "";

  /**
   * Indexed specs and the fields holding each one's identifier and ICAO region.
   */
  private static final Map<String, List<String>> FIELDS = Map.of(
      "Waypoint", List.of("waypointIdentifier", "waypointIcaoRegion"),
      "VhfNavaid", List.of("vhfIdentifier", "vhfIcaoRegion"),
      "NdbNavaid", List.of("ndbIdentifier", "ndbIcaoRegion"),
      "Runway", List.of("runwayIdentifier", "airportIcaoRegion"),
      "Airport", List.of("airportIdentifier", "airportIcaoRegion"),
      "Heliport", List.of("heliportIdentifier", "heliportIcaoRegion")
  );

  private final List<Indexed> specs = new ArrayList<>();
  private final Map<String, String> locations = new HashMap<>();
  private final Map<String, String> byIdentifier = new HashMap<>();

  ArincFixIndex(ArincVersion version) {
    for (RecordSpec spec : version.specs()) {
      String name = spec.getClass().getSimpleName().replaceAll("Spec$", "");
      List<String> fields = FIELDS.get(name);
      if (fields != null) {
        specs.add(new Indexed(spec, ArincRecordParser.standard(spec), fields.get(0), fields.get(1)));
      }
    }
  }

  /**
   * Indexes the line if it is a fix record.
   */
  void accept(String line) {
    for (Indexed indexed : specs) {
      if (indexed.spec().matchesRecord(line)) {
        parse(indexed.parser(), line).ifPresent(record -> add(indexed, record));
        return;
      }
    }
  }

  /**
   * Returns the coordinates of a leg's fix, or an empty string if the leg has no fix or it has not been indexed.
   */
  String locate(ArincRecord leg) {
    String identifier = raw(leg, "fixIdentifier");
    if (identifier.isEmpty()) {
      return "";
    }
    String section = raw(leg, "fixSectionCode");
    String region = raw(leg, "fixIcaoRegion");
    String port = section.equals("P") || section.equals("H") ? raw(leg, "airportIdentifier") : "";
    String location = locations.get(key(section + raw(leg, "fixSubSectionCode"), port, identifier, region));
    if (location == null) {
      location = byIdentifier.getOrDefault(identifier + "|" + region, AMBIGUOUS);
    }
    return location;
  }

  private void add(Indexed indexed, ArincRecord record) {
    String identifier = raw(record, indexed.identifier());
    String region = raw(record, indexed.region());
    String location = location(record, "latitude", "longitude")
        .or(() -> location(record, "dmeLatitude", "dmeLongitude"))
        .orElse(null);
    if (identifier.isEmpty() || location == null) {
      return;
    }

    String section = raw(record, "sectionCode");
    String subsection = raw(record, "subSectionCode") + raw(record, "enrouteSubSectionCode")
        + raw(record, "terminalSubSectionCode");
    String port = "";
    if (section.equals("P") || section.equals("H")) {
      port = raw(record, "airportIdentifier").isEmpty() ? raw(record, "heliportIdentifier") : raw(record, "airportIdentifier");
    }
    locations.put(key(section + subsection, port, identifier, region), location);
    byIdentifier.merge(identifier + "|" + region, location, (a, b) -> a.equals(b) ? a : AMBIGUOUS);
  }

  private static String key(String section, String port, String identifier, String region) {
    return section + "|" + port + "|" + identifier + "|" + region;
  }

  private static Optional<String> location(ArincRecord record, String latitude, String longitude) {
    try {
      Optional<Object> lat = record.optionalField(latitude);
      Optional<Object> lon = record.optionalField(longitude);
      if (lat.isPresent() && lon.isPresent() && lat.get() instanceof Double y && lon.get() instanceof Double x) {
        return Optional.of(Layout.location(y, x));
      }
    } catch (RuntimeException e) {
      // Absent or undecodable coordinates leave the fix without a location.
    }
    return Optional.empty();
  }

  private static Optional<ArincRecord> parse(ArincRecordParser parser, String line) {
    try {
      return parser.parse(line);
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private record Indexed(RecordSpec spec, ArincRecordParser parser, String identifier, String region) {
  }
}
