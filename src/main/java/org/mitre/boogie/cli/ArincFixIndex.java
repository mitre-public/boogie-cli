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
 * Coordinates of the fixes and recommended navaids that fixed-width ARINC 424 legs refer to, collected while a file is
 * streamed.
 * <p>
 * A leg names its fix by identifier, ICAO region, and section and subsection, e.g. {@code GOSHI K6 PC} for a terminal
 * waypoint, plus its own airport for terminal fixes; procedure legs name their recommended navaid the same way, e.g.
 * {@code IBOS K6 PI} for a localizer. Waypoints, VHF navaids, NDBs, localizers, runways, airports and heliports are
 * indexed under the same key. A fix or navaid not found that way, such as an airway leg's navaid, which has no section,
 * is looked up by identifier and region alone, when that is unambiguous.
 */
final class ArincFixIndex {

  private static final String AMBIGUOUS = "";

  /**
   * Indexed specs and the fields holding each one's identifier, ICAO region, latitude and longitude.
   */
  private static final Map<String, List<String>> FIELDS = Map.of(
      "Waypoint", List.of("waypointIdentifier", "waypointIcaoRegion", "latitude", "longitude"),
      "VhfNavaid", List.of("vhfIdentifier", "vhfIcaoRegion", "latitude", "longitude"),
      "NdbNavaid", List.of("ndbIdentifier", "ndbIcaoRegion", "latitude", "longitude"),
      "LocalizerGlideSlope", List.of("localizerIdentifier", "airportIcaoRegion", "localizerLatitude", "localizerLongitude"),
      "Runway", List.of("runwayIdentifier", "airportIcaoRegion", "latitude", "longitude"),
      "Airport", List.of("airportIdentifier", "airportIcaoRegion", "latitude", "longitude"),
      "Heliport", List.of("heliportIdentifier", "heliportIcaoRegion", "latitude", "longitude")
  );

  private final List<Indexed> specs = new ArrayList<>();
  private final Map<String, String> locations = new HashMap<>();
  private final Map<String, String> byIdentifier = new HashMap<>();

  ArincFixIndex(ArincVersion version) {
    for (RecordSpec spec : version.specs()) {
      String name = spec.getClass().getSimpleName().replaceAll("Spec$", "");
      List<String> fields = FIELDS.get(name);
      if (fields != null) {
        specs.add(new Indexed(spec, ArincRecordParser.standard(spec), fields.get(0), fields.get(1), fields.get(2),
            fields.get(3)));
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
    return locate(leg, raw(leg, "fixIdentifier"), raw(leg, "fixIcaoRegion"),
        raw(leg, "fixSectionCode"), raw(leg, "fixSubSectionCode"));
  }

  /**
   * Returns the coordinates of a leg's recommended navaid, or an empty string if it has none or it has not been indexed.
   */
  String locateNavaid(ArincRecord leg) {
    return locate(leg, raw(leg, "recommendedNavaidIdentifier"), raw(leg, "recommendedNavaidIcaoRegion"),
        raw(leg, "recommendedNavaidSectionCode"), raw(leg, "recommendedNavaidSubSectionCode"));
  }

  private String locate(ArincRecord leg, String identifier, String region, String section, String subsection) {
    if (identifier.isEmpty()) {
      return "";
    }
    String port = section.equals("P") || section.equals("H") ? raw(leg, "airportIdentifier") : "";
    String location = section.isEmpty() ? null : locations.get(key(section + subsection, port, identifier, region));
    if (location == null) {
      location = byIdentifier.getOrDefault(identifier + "|" + region, AMBIGUOUS);
    }
    return location;
  }

  private void add(Indexed indexed, ArincRecord record) {
    String identifier = raw(record, indexed.identifier());
    String region = raw(record, indexed.region());
    String location = location(record, indexed.latitude(), indexed.longitude())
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

  private record Indexed(RecordSpec spec, ArincRecordParser parser, String identifier, String region, String latitude,
      String longitude) {
  }
}
