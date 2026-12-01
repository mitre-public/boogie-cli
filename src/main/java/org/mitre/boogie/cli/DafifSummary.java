package org.mitre.boogie.cli;

import static java.util.Map.entry;
import static org.mitre.boogie.cli.Layout.header;
import static org.mitre.boogie.cli.Layout.joined;
import static org.mitre.boogie.cli.Layout.legAt;
import static org.mitre.boogie.cli.Layout.line;
import static org.mitre.boogie.cli.Layout.list;
import static org.mitre.boogie.cli.Layout.missing;
import static org.mitre.boogie.cli.Layout.number;
import static org.mitre.boogie.cli.Layout.pad;
import static org.mitre.boogie.cli.Layout.sequence;
import static org.mitre.boogie.cli.Layout.tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.mitre.boogie.cli.DafifReader.DafifRecord;
import org.mitre.boogie.cli.DafifReader.Row;

/**
 * Formats compact summaries of DAFIF records, in the same layout as the ARINC 424 views.
 */
final class DafifSummary {

  private static final int WIDTH = 100;

  /**
   * DAFIF {@code MAG_VAR}: hemisphere, degrees, minutes and tenths of a minute, then the month and year, e.g.
   * {@code W014044 0125}.
   */
  private static final Pattern VARIATION = Pattern.compile("([EW])(\\d{3})(\\d{2})(\\d)(?:\\s+(\\d{2})(\\d{2}))?");

  /**
   * DAFIF frequencies in thousandths of the unit that follows, e.g. {@code 112700M} or {@code 400000K}.
   */
  private static final Pattern FREQUENCY = Pattern.compile("(\\d+)\\s*([KM])");

  private static final Map<String, String> AIRPORT_TYPES = Map.of(
      "A", "civil",
      "B", "joint civil and military",
      "C", "military",
      "D", "civil, minor or no facilities"
  );

  private static final Map<String, String> NAVAID_TYPES = Map.of(
      "1", "VOR",
      "2", "VORTAC",
      "3", "TACAN",
      "4", "VOR-DME",
      "5", "NDB",
      "7", "NDB-DME",
      "9", "DME"
  );

  private static final Map<String, String> ILS_COMPONENTS = Map.ofEntries(
      entry("B", "Back course marker"),
      entry("D", "DME"),
      entry("G", "Glide slope"),
      entry("I", "Inner marker"),
      entry("L", "Locator"),
      entry("M", "Middle marker"),
      entry("O", "Outer marker"),
      entry("P", "MLS DME"),
      entry("S", "MLS localizer"),
      entry("V", "MLS glide slope"),
      entry("Z", "Localizer")
  );

  private static final Map<String, String> PROCEDURES = Map.of("1", "STAR", "2", "SID", "3", "Approach");

  private static final Map<String, String> SEGMENT_TYPES = Map.ofEntries(
      entry("1", "SID runway transition"),
      entry("2", "SID common route"),
      entry("3", "SID enroute transition"),
      entry("4", "RNAV SID runway transition"),
      entry("5", "RNAV SID common route"),
      entry("6", "RNAV enroute transition"),
      entry("7", "profile descent enroute transition"),
      entry("8", "profile descent common route"),
      entry("9", "profile descent runway transition"),
      entry("A", "approach transition"),
      entry("B", "ILS back course"),
      entry("C", "ILS CAT II"),
      entry("D", "VOR-DME/VORTAC"),
      entry("E", "VOR circling"),
      entry("F", "NDB circling"),
      entry("G", "RNAV (GPS) non-precision"),
      entry("H", "ILS CAT III"),
      entry("I", "ILS"),
      entry("J", "GLS"),
      entry("K", "WAAS"),
      entry("L", "localizer only"),
      entry("M", "MLS"),
      entry("N", "NDB"),
      entry("O", "RNAV (GPS) overlay"),
      entry("P", "PAR"),
      entry("Q", "NDB-DME"),
      entry("R", "RNAV"),
      entry("S", "VOR"),
      entry("T", "TACAN"),
      entry("U", "MLS CAT II"),
      entry("V", "VOR, no DME"),
      entry("W", "ADF"),
      entry("X", "LDA"),
      entry("Y", "SDF"),
      entry("Z", "MLS CAT III")
  );

  private static final Map<String, String> BOUNDARY_TYPES = Map.ofEntries(
      entry("01", "advisory area"),
      entry("02", "ADIZ"),
      entry("03", "ARTCC"),
      entry("04", "area control center"),
      entry("05", "buffer zone"),
      entry("06", "control area"),
      entry("07", "control zone"),
      entry("08", "FIR"),
      entry("09", "oceanic control area"),
      entry("10", "radar area"),
      entry("11", "terminal control area"),
      entry("12", "UIR"),
      entry("13", "mode C area"),
      entry("14", "other"),
      entry("15", "functional airspace block")
  );

  private static final Map<String, String> SUAS_TYPES = Map.of(
      "A", "alert",
      "D", "danger",
      "M", "military operations area",
      "P", "prohibited",
      "R", "restricted",
      "T", "temporary reserved",
      "W", "warning"
  );

  private static final Map<String, String> SHAPES = Map.of(
      "A", "point",
      "B", "great circle",
      "C", "circle",
      "G", "generalized",
      "H", "rhumb line",
      "L", "counterclockwise arc",
      "R", "clockwise arc"
  );

  private DafifSummary() {
  }

  static String format(DafifRecord display) {
    StringBuilder result = new StringBuilder();
    switch (display.selection().kind()) {
      case AIRPORT -> airport(result, display);
      case RUNWAY -> runway(result, display.head(), display.airport());
      case ILS -> ils(result, display.head(), display.airport());
      case NAVAID -> navaid(result, display.head());
      case WAYPOINT -> waypoint(result, display.head());
      case AIRWAY -> airway(result, display.members());
      case PROCEDURE -> procedure(result, display.members());
      case BOUNDARY, SUAS -> airspace(result, display);
      case GENERIC -> generic(result, display);
    }
    return result.toString();
  }

  private static void airport(StringBuilder result, DafifRecord display) {
    Row airport = display.head();
    header(result, airportName(airport, airport.get("airportIdentification")), clean(airport.get("name")));
    line(result, "Coordinates: " + coordinates(airport, "degreesLatitude", "degreesLongitude")
        + " | Elevation: " + unit(airport.get("elevation"), "ft"));
    line(result, joined(
        " | ",
        "DAFIF ID: " + missing(clean(airport.get("airportIdentification"))),
        labelled("FAA/host ID", clean(airport.get("faaHostCountryIdentifier"))),
        labelled("Type", coded(airport.get("airportType"), AIRPORT_TYPES)),
        labelled("Magnetic variation", variation(airport.get("magneticVariation")))
    ));
    line(result, "Runways: " + list(display.members().stream()
        .map(DafifSummary::runwayName)
        .sorted()
        .toList()));

    Map<String, Set<String>> procedures = display.procedures();
    procedures(result, "SIDs", procedures.get("2"));
    procedures(result, "STARs", procedures.get("1"));
    procedures(result, "Approaches", procedures.get("3"));
  }

  private static void procedures(StringBuilder result, String label, Set<String> names) {
    if (names != null && !names.isEmpty()) {
      line(result, label + " (" + names.size() + "): " + String.join(", ", names));
    }
  }

  private static void runway(StringBuilder result, Row runway, Row airport) {
    header(result, airportName(airport, runway.get("airportIdentification")) + " " + runwayName(runway), "");
    line(result, joined(
        " | ",
        "Length: " + unit(runway.get("length"), "ft"),
        "Width: " + unit(runway.get("width"), "ft"),
        labelled("Surface", clean(runway.get("surface")))
    ));
    runwayEnd(result, runway, "lowEnd");
    runwayEnd(result, runway, "highEnd");
  }

  private static void runwayEnd(StringBuilder result, Row runway, String end) {
    String identifier = runway.get(end + "Identifier");
    if (identifier.isEmpty()) {
      return;
    }
    line(result, joined(
        " | ",
        clean(identifier) + ": " + coordinates(runway, end + "DegreesLatitude", end + "DegreesLongitude"),
        labelled("Elevation", number(runway.get(end + "Elevation")), "ft"),
        labelled("Magnetic heading", number(runway.get(end + "MagneticHeading")), "°"),
        labelled("Displaced threshold", number(runway.get(end + "DisplacedThreshold")), "ft")
    ));
  }

  private static String runwayName(Row runway) {
    return clean(joined("/", runway.get("lowEndIdentifier"), runway.get("highEndIdentifier")));
  }

  private static void ils(StringBuilder result, Row ils, Row airport) {
    String runway = ils.get("runwayIdentifier");
    String component = coded(ils.get("componentType"), ILS_COMPONENTS);
    header(
        result,
        airportName(airport, ils.get("airportIdentification")) + (runway.isEmpty() ? "" : " RW" + clean(runway)),
        joined(" ", component, clean(ils.get("ilsNavaidIdentifier")))
    );
    line(result, joined(
        " | ",
        "Coordinates: " + coordinates(ils, "degreesLatitude", "degreesLongitude"),
        labelled("Elevation", number(ils.get("ilsNavaidElevation")), "ft"),
        labelled("Frequency", frequency(ils.get("navaidFrequency"))),
        labelled("Channel", clean(ils.get("navaidChannel")))
    ));
    line(result, joined(
        " | ",
        labelled("Name", clean(ils.get("name"))),
        labelled("Category", clean(ils.get("ilsMlsCategory"))),
        labelled("Course", number(ils.get("ilsBearingCourse")), "°"),
        labelled("Glide slope", number(ils.get("ilsGlideSlopeAngle")), "°"),
        labelled("TCH", number(ils.get("thresholdCrossingHeight")), "ft"),
        labelled("Magnetic variation", variation(ils.get("magneticVariation")))
    ));
  }

  private static void navaid(StringBuilder result, Row navaid) {
    header(result, clean(navaid.get("navaidIdentifier")), clean(navaid.get("name")));
    line(result, joined(
        " | ",
        "Coordinates: " + coordinates(navaid, "degreesLatitude", "degreesLongitude"),
        "Frequency: " + missing(frequency(navaid.get("navaidFrequencyNav"))),
        labelled("Type", coded(navaid.get("navaidType"), NAVAID_TYPES))
    ));
    line(result, joined(
        " | ",
        "Country: " + missing(clean(navaid.get("countryCode"))),
        labelled("ICAO region", clean(navaid.get("icaoRegion"))),
        labelled("Channel", clean(navaid.get("navaidChannel"))),
        labelled("Class", clean(navaid.get("navaidRadioClassCode"))),
        labelled("Elevation", number(navaid.get("ilsNavaidElevation")), "ft"),
        labelled("Magnetic variation", variation(navaid.get("magneticVariation")))
    ));
  }

  private static void waypoint(StringBuilder result, Row waypoint) {
    header(result, clean(waypoint.get("waypointIdentifierWptIdent")), clean(waypoint.get("waypointDescriptionName")));
    line(result, "Coordinates: " + coordinates(waypoint, "degreesLatitude", "degreesLongitude"));
    line(result, joined(
        " | ",
        "Country: " + missing(clean(waypoint.get("countryCode"))),
        labelled("ICAO", clean(waypoint.get("icaoCode"))),
        labelled("Type", clean(waypoint.get("waypointType"))),
        labelled("Usage", clean(waypoint.get("waypointUsageCode"))),
        labelled("Magnetic variation", variation(waypoint.get("magneticVariation")))
    ));
  }

  private static void airway(StringBuilder result, List<Row> segments) {
    Row first = segments.get(0);
    header(result, clean(first.get("atsIdentifier")),
        "Airway (" + segments.size() + (segments.size() == 1 ? " segment)" : " segments)"));
    line(result, joined(
        " | ",
        "ICAO: " + missing(clean(first.get("icaoCode"))),
        labelled("Type", clean(first.get("atsRouteType"))),
        labelled("Level", clean(first.get("level"))),
        labelled("Status", clean(first.get("atsRouteStatus")))
    ));
    List<String> from = Layout.locationColumn(segments.stream()
        .map(segment -> location(segment, "waypoint1DegreesLatitude", "waypoint1DegreesLongitude"))
        .toList());
    List<String> to = Layout.locationColumn(segments.stream()
        .map(segment -> location(segment, "waypoint2DegreesLatitude", "waypoint2DegreesLongitude"))
        .toList());
    for (int i = 0; i < segments.size(); i++) {
      Row segment = segments.get(i);
      line(result, "  " + sequence(segment.get("atsRouteSequenceNumber"), 4) + " "
          + pad(clean(segment.get("atsRouteDirection")), 1) + " "
          + pad(clean(segment.get("waypoint1WaypointIdentifierWptIdent")), 5) + column(from.get(i)) + " → "
          + pad(clean(segment.get("waypoint2WaypointIdentifierWptIdent")), 5) + column(to.get(i))
          + parts(
              tag("crs", number(segment.get("atsRouteOutboundMagneticCourse")), "°"),
              tag("dist", number(segment.get("atsRouteDistance")), "NM"),
              tag("min", altitude(segment.get("minimumAltitude")), ""),
              tag("lower", altitude(segment.get("lowerLimit")), ""),
              tag("upper", altitude(segment.get("upperLimit")), "")
          ));
    }
  }

  private static void procedure(StringBuilder result, List<Row> legs) {
    Row first = legs.get(0);
    String type = PROCEDURES.getOrDefault(first.get("terminalProcedureType"), "Procedure");
    String name = clean(DafifReader.procedureName(first.get("terminalIdentifier")));
    header(
        result,
        airportName(first.get("icaoCode"), first.get("airportIdentification")) + " "
            + clean(DafifReader.procedureCode(first.get("terminalIdentifier"))),
        type + (name.isEmpty() ? "" : ": " + name) + " (" + legs.size() + (legs.size() == 1 ? " leg)" : " legs)")
    );

    List<String> locations = Layout.locationColumn(legs.stream()
        .map(leg -> location(leg, "waypointDegreesLatitude", "waypointDegreesLongitude"))
        .toList());
    String transition = null;
    for (int i = 0; i < legs.size(); i++) {
      Row leg = legs.get(i);
      String segmentType = leg.get("terminalApproachType");
      String current = segmentType + "|" + leg.get("transitionIdentifier");
      if (!current.equals(transition)) {
        transition = current;
        String identifier = clean(leg.get("transitionIdentifier"));
        String description = SEGMENT_TYPES.getOrDefault(segmentType, "");
        line(result, (identifier.isEmpty() ? "Common route" : "Transition " + identifier)
            + " (type " + missing(clean(segmentType)) + (description.isEmpty() ? "" : ", " + description) + ")");
      }
      line(result, legAt(
          sequence(leg.get("terminalSequenceNumber"), 3),
          clean(leg.get("trackDescriptionCode")),
          clean(leg.get("termSegWaypointIdentifier")),
          locations.get(i),
          tag("turn", clean(leg.get("terminalSegmentTurnDirection")), ""),
          tag("crs", number(leg.get("terminalMagneticCourse")), "°"),
          tag("dist", number(leg.get("distance")), "NM"),
          legAltitude(leg),
          tag("spd", number(leg.get("speedLimit1")), "kt"),
          tag("arc", number(leg.get("arcRadius")), "NM"),
          tag("center", clean(leg.get("arcWaypointIdentifier")), ""),
          navaid(leg)
      ));
    }
  }

  private static String legAltitude(Row leg) {
    String first = altitude(leg.get("altitude1"));
    String second = altitude(leg.get("altitude2"));
    if (first.isEmpty() && second.isEmpty()) {
      return "";
    }
    return "alt " + clean(leg.get("altitudeDescription")) + missing(first) + (second.isEmpty() ? "" : "/" + second);
  }

  private static String navaid(Row leg) {
    String navaid = clean(leg.get("navaid1Identifier"));
    if (navaid.isEmpty()) {
      return "";
    }
    String bearing = number(leg.get("fix1Bearing"));
    String distance = number(leg.get("fix1Distance"));
    return "nav " + navaid + (bearing.isEmpty() ? "" : " " + bearing + "°") + (distance.isEmpty() ? "" : "/" + distance + " NM");
  }

  private static void airspace(StringBuilder result, DafifRecord display) {
    Row parent = display.head();
    boolean boundary = display.selection().kind() == DafifReader.Kind.BOUNDARY;
    String identifier = clean(boundary ? parent.get("boundaryIdentification") : parent.get("suasIdentification"));
    String sector = clean(parent.get("sector"));
    header(result, identifier + (sector.isEmpty() ? "" : " " + sector), clean(parent.get("name")));
    line(result, joined(
        " | ",
        boundary
            ? "Type: " + missing(coded(parent.get("boundaryType"), BOUNDARY_TYPES))
            : "Type: " + missing(coded(parent.get("specialUseAirspaceType"), SUAS_TYPES)),
        labelled("ICAO", clean(parent.get("icaoCode"))),
        labelled("Class", clean(parent.get("airspaceClass"))),
        labelled("Controlling authority", clean(parent.get("controllingAuthority")))
    ));
    line(result, joined(
        " | ",
        "Altitude: " + missing(altitude(parent.get("lowerAltitude"))) + " to " + missing(altitude(parent.get("upperAltitude"))),
        labelled("Times", clean(parent.get("suasEffectiveTimes"))),
        labelled("Weather", clean(parent.get("suasWeather"))),
        labelled("Communications", clean(joined(" ",
            parent.get("communicationName"), parent.get("communicationsFrequency1"), parent.get("communicationsFrequency2"))))
    ));

    List<Row> segments = display.members();
    line(result, "Segments (" + segments.size() + ")" + (segments.isEmpty() ? ": -" : ":"));
    for (Row segment : segments) {
      String shape = segment.get("shape");
      String text = "  " + sequence(segment.get("segmentNumber"), 4) + " " + pad(clean(shape), 1) + " "
          + SHAPES.getOrDefault(shape, "");
      text += switch (shape) {
        case "C" -> parts(
            "center " + coordinates(segment, "latitude0", "longitude0"),
            tag("radius", number(segment.get("radius1")), "NM"));
        case "L", "R" -> parts(
            coordinates(segment, "latitude1", "longitude1") + " → " + coordinates(segment, "latitude2", "longitude2"),
            "center " + coordinates(segment, "latitude0", "longitude0"),
            tag("radius", number(segment.get("radius1")), "NM"));
        case "A" -> parts(coordinates(segment, "latitude1", "longitude1"));
        default -> parts(
            coordinates(segment, "latitude1", "longitude1") + " → " + coordinates(segment, "latitude2", "longitude2"));
      };
      line(result, text);
    }
  }

  private static void generic(StringBuilder result, DafifRecord display) {
    Row row = display.head();
    List<String> identifiers = DafifReader.identifiers(display.selection(), row, null);
    String heading = identifiers.isEmpty() ? display.selection().label() : clean(String.join(" ", identifiers));
    header(result, heading, clean(row.get("name")));

    List<String> fields = new ArrayList<>();
    for (String field : DafifReader.fieldNames(row.type())) {
      String value = clean(row.get(field));
      if (!value.isEmpty()) {
        fields.add(field + "=" + value);
      }
    }

    StringBuilder current = new StringBuilder();
    for (String field : fields) {
      if (current.length() > 0 && current.length() + field.length() + 3 > WIDTH) {
        line(result, current.toString());
        current.setLength(0);
      }
      current.append(current.length() == 0 ? "" : " | ").append(field);
    }
    if (current.length() > 0) {
      line(result, current.toString());
    }
  }

  private static String parts(String... parts) {
    StringBuilder result = new StringBuilder();
    for (String part : parts) {
      if (!part.isEmpty()) {
        result.append("  ").append(part);
      }
    }
    return result.toString();
  }

  /**
   * Names an airport by its ICAO code, falling back to its DAFIF identifier.
   */
  private static String airportName(Row airport, String identifier) {
    return airportName(airport == null ? "" : airport.get("icaoCode"), identifier);
  }

  private static String airportName(String icao, String identifier) {
    return clean(icao.isEmpty() ? identifier : icao);
  }

  /**
   * Returns a fix's coordinates for a leg's location column, or an empty string when they are absent.
   */
  private static String location(Row row, String latitude, String longitude) {
    String coordinates = coordinates(row, latitude, longitude);
    return coordinates.equals("-") ? "" : coordinates;
  }

  /**
   * Pads a location column entry, or returns an empty string when the column is omitted.
   */
  private static String column(String location) {
    return location == null ? "" : "  " + String.format(Locale.ROOT, "%-" + Layout.LOCATION_WIDTH + "s", location);
  }

  private static String coordinates(Row row, String latitude, String longitude) {
    try {
      return String.format(Locale.ROOT, "%.6f, %.6f",
          Double.parseDouble(row.get(latitude)), Double.parseDouble(row.get(longitude)));
    } catch (NumberFormatException e) {
      return "-";
    }
  }

  /**
   * Formats a DAFIF magnetic variation such as {@code W014044 0125} as decimal degrees, e.g. {@code 14.1° W}.
   */
  static String variation(String value) {
    Matcher matcher = VARIATION.matcher(value.strip());
    if (!matcher.matches()) {
      return clean(value);
    }
    double degrees = Integer.parseInt(matcher.group(2)) + (Integer.parseInt(matcher.group(3)) + Integer.parseInt(matcher.group(4)) / 10.0) / 60;
    return Layout.variation(Math.round(degrees * 10) / 10.0, matcher.group(1));
  }

  /**
   * Formats a DAFIF frequency such as {@code 112700M} as {@code 112.70 MHz} or {@code 400000K} as {@code 400 kHz}.
   */
  static String frequency(String value) {
    Matcher matcher = FREQUENCY.matcher(value.strip());
    if (!matcher.matches()) {
      return value.strip().equals("U") ? "" : clean(value);
    }
    double frequency = Long.parseLong(matcher.group(1)) / 1000.0;
    return matcher.group(2).equals("M")
        ? String.format(Locale.ROOT, "%.2f MHz", frequency)
        : Layout.number(frequency) + " kHz";
  }

  /**
   * Removes leading zeros from a numeric altitude, e.g. {@code 03000}, and leaves flight levels and words unchanged.
   */
  private static String altitude(String value) {
    String stripped = clean(value);
    return stripped.chars().allMatch(Character::isDigit) && !stripped.isEmpty() ? number(stripped) : stripped;
  }

  private static String coded(String code, Map<String, String> descriptions) {
    String description = descriptions.get(code);
    return description == null ? clean(code) : description;
  }

  private static String unit(String value, String unit) {
    String number = number(value);
    return number.isEmpty() ? "-" : number + (unit.equals("°") ? unit : " " + unit);
  }

  /**
   * Formats a numeric value, or returns an empty string for {@code U} (unknown) and other non-numeric values, so units
   * are never attached to them.
   */
  private static String number(String value) {
    String cleaned = clean(value);
    String formatted = Layout.number(cleaned);
    return formatted.equals(cleaned) && !cleaned.matches("-?\\d+(\\.\\d+)?") ? "" : formatted;
  }

  private static String clean(String value) {
    return RecordSummary.clean(value);
  }

  private static String labelled(String label, String value) {
    return value.isEmpty() ? "" : label + ": " + value;
  }

  private static String labelled(String label, String value, String unit) {
    return value.isEmpty() ? "" : label + ": " + value + (unit.equals("°") ? unit : " " + unit);
  }
}
