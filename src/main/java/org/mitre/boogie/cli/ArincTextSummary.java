package org.mitre.boogie.cli;

import static org.mitre.boogie.cli.ArincTextReader.raw;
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
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.mitre.boogie.cli.ArincTextReader.TextRecord;
import org.mitre.tdp.boogie.arinc.ArincRecord;
import org.mitre.tdp.boogie.arinc.RecordField;

/**
 * Formats compact summaries of fixed-width ARINC 424 records.
 */
final class ArincTextSummary {

  private static final int WIDTH = 100;

  private static final Set<String> BOILERPLATE = Set.of(
      "recordType",
      "customerAreaCode",
      "sectionCode",
      "subSectionCode",
      "enrouteSubSectionCode",
      "terminalSubSectionCode",
      "continuationRecordNumber",
      "fileRecordNumber",
      "lastUpdateCycle",
      "lastUpdatedCycle",
      "cycle"
  );

  private ArincTextSummary() {
  }

  static String format(TextRecord display) {
    ArincRecord record = display.head();
    StringBuilder result = new StringBuilder();

    switch (display.selection().label()) {
      case "Airport" -> airport(result, display);
      case "Runway" -> runway(result, record);
      case "Waypoint" -> waypoint(result, record);
      case "NdbNavaid" -> ndb(result, record);
      case "VhfNavaid" -> vhf(result, record);
      case "Heliport" -> heliport(result, record);
      case "HoldingPattern" -> holding(result, record);
      case "AirwayLeg" -> airway(result, display.members(), locations(display), navaidLocations(display));
      case "ProcedureLeg" -> procedure(result, display.members(), locations(display), navaidLocations(display));
      case "ControlledAirspaceLeg", "RestrictiveAirspaceLeg" -> airspace(result, display);
      case "FirUirLeg" -> firUir(result, display.members());
      default -> generic(result, display);
    }

    return result.toString();
  }

  private static void airport(StringBuilder result, TextRecord display) {
    ArincRecord airport = display.head();
    header(result, text(airport, "airportIdentifier"), text(airport, "airportFullName"));
    line(result, "Coordinates: " + coordinates(airport, "latitude", "longitude")
        + " | Elevation: " + unit(airport, "airportElevation", "ft"));
    line(result, joined(
        " | ",
        "ICAO region: " + missing(text(airport, "airportIcaoRegion")),
        labelled("IATA", text(airport, "iataDesignator")),
        labelled("Magnetic variation", variation(airport, "magneticVariation")),
        labelled("Longest runway", text(airport, "longestRunway"), "ft"),
        labelled("Transition altitude", text(airport, "transitionAltitude"), "ft")
    ));
    line(result, "Runways: " + list(display.members().stream()
        .map(runway -> text(runway, "runwayIdentifier"))
        .toList()));

    Map<Character, Set<String>> procedures = display.procedures();
    procedures(result, "SIDs", procedures.get('D'));
    procedures(result, "STARs", procedures.get('E'));
    procedures(result, "Approaches", procedures.get('F'));
  }

  private static void procedures(StringBuilder result, String label, Set<String> names) {
    if (names != null && !names.isEmpty()) {
      line(result, label + " (" + names.size() + "): " + String.join(", ", names));
    }
  }

  private static void runway(StringBuilder result, ArincRecord runway) {
    header(
        result,
        text(runway, "airportIdentifier") + " " + text(runway, "runwayIdentifier"),
        text(runway, "runwayDescription")
    );
    line(result, "Coordinates: " + coordinates(runway, "latitude", "longitude")
        + " | Threshold elevation: " + unit(runway, "landingThresholdElevation", "ft"));
    line(result, joined(
        " | ",
        "Length: " + unit(runway, "runwayLength", "ft"),
        "Width: " + unit(runway, "runwayWidth", "ft"),
        labelled("Magnetic bearing", text(runway, "runwayMagneticBearing"), "°"),
        labelled("Displaced threshold", text(runway, "thresholdDisplacementDistance"), "ft"),
        labelled("TCH", text(runway, "thresholdCrossingHeight"), "ft")
    ));

    String ils = text(runway, "ilsMlsGlsIdentifier");
    if (!ils.isEmpty()) {
      String category = text(runway, "ilsMlsGlsCategory");
      line(result, "Landing system: " + ils + (category.isEmpty() ? "" : " (category " + category + ")"));
    }
  }

  private static void waypoint(StringBuilder result, ArincRecord waypoint) {
    header(result, text(waypoint, "waypointIdentifier"), text(waypoint, "waypointNameDescription"));
    line(result, "Coordinates: " + coordinates(waypoint, "latitude", "longitude"));

    String area = text(waypoint, "airportIdentifier");
    line(result, joined(
        " | ",
        "ICAO region: " + missing(text(waypoint, "waypointIcaoRegion")),
        "Area: " + (area.isEmpty() || area.equals("ENRT") ? "enroute" : "terminal " + area),
        labelled("Type", text(waypoint, "waypointType")),
        labelled("Usage", text(waypoint, "waypointUsage")),
        labelled("Magnetic variation", variation(waypoint, "magneticVariation"))
    ));
  }

  private static void ndb(StringBuilder result, ArincRecord ndb) {
    header(result, text(ndb, "ndbIdentifier"), text(ndb, "ndbNavaidName"));
    line(result, joined(
        " | ",
        "Coordinates: " + coordinates(ndb, "latitude", "longitude"),
        "Frequency: " + unit(ndb, "ndbFrequency", "kHz"),
        labelled("Class", text(ndb, "navaidClass"))
    ));
    line(result, joined(
        " | ",
        "ICAO region: " + missing(text(ndb, "ndbIcaoRegion")),
        labelled("Airport", text(ndb, "airportIdentifier")),
        labelled("Magnetic variation", variation(ndb, "magneticVariation"))
    ));
  }

  private static void vhf(StringBuilder result, ArincRecord vhf) {
    header(result, text(vhf, "vhfIdentifier"), text(vhf, "vhfNavaidName"));

    // The V18 field spec stores VHF frequencies in hundreds of kHz; e.g. 1127.0 is 112.70 MHz.
    String frequency = value(vhf, "vhfFrequency")
        .filter(Double.class::isInstance)
        .map(Double.class::cast)
        .map(mhz -> String.format(Locale.ROOT, "%.2f MHz", mhz / 10))
        .orElse("-");
    line(result, joined(
        " | ",
        "Coordinates: " + coordinates(vhf, "latitude", "longitude"),
        "Frequency: " + frequency,
        labelled("Class", text(vhf, "navaidClass"))
    ));

    String dme = text(vhf, "dmeIdentifier");
    line(result, joined(
        " | ",
        "ICAO region: " + missing(text(vhf, "vhfIcaoRegion")),
        labelled("Airport", text(vhf, "airportIdentifier")),
        dme.isEmpty() ? "" : "DME: " + dme + " at " + coordinates(vhf, "dmeLatitude", "dmeLongitude")
            + (text(vhf, "dmeElevation").isEmpty() ? "" : ", elevation " + text(vhf, "dmeElevation") + " ft"),
        labelled("Station declination", variation(vhf, "stationDeclination"))
    ));
  }

  private static void heliport(StringBuilder result, ArincRecord heliport) {
    header(result, text(heliport, "heliportIdentifier"), text(heliport, "heliportFullName"));
    line(result, "Coordinates: " + coordinates(heliport, "latitude", "longitude")
        + " | Elevation: " + unit(heliport, "heliportElevation", "ft"));
    line(result, joined(
        " | ",
        "ICAO region: " + missing(text(heliport, "heliportIcaoRegion")),
        labelled("IATA", text(heliport, "iataDesignator")),
        labelled("Helipad", text(heliport, "helipadIdentifier")),
        labelled("Magnetic variation", variation(heliport, "magneticVariation"))
    ));
  }

  private static void holding(StringBuilder result, ArincRecord hold) {
    header(result, text(hold, "fixIdentifier"), text(hold, "holdingName"));
    String area = text(hold, "regionCode");
    line(result, joined(
        " | ",
        "Fix region: " + missing(text(hold, "fixIcaoRegion")),
        "Area: " + (area.isEmpty() || area.equals("ENRT") ? "enroute" : "terminal " + area),
        labelled("Duplicate", text(hold, "duplicateIdentifier"))
    ));
    line(result, joined(
        " | ",
        "Inbound course: " + unit(hold, "inboundHoldingCourse", "°"),
        labelled("Turn", text(hold, "turnDirection")),
        labelled("Leg length", text(hold, "legLength"), "NM"),
        // Leg time is recorded in tenths of a minute.
        labelled("Leg time", value(hold, "legTime")
            .filter(Integer.class::isInstance)
            .map(tenths -> number((Integer) tenths / 10.0))
            .orElse(""), "min"),
        labelled("Minimum altitude", text(hold, "minimumAltitude"), "ft"),
        labelled("Maximum altitude", text(hold, "maxAltitude"), "ft"),
        labelled("Speed", text(hold, "holdingSpeed"), "kt")
    ));
  }

  /**
   * Returns the location column for a group's legs; see {@link Layout#locationColumn(List)}.
   */
  private static List<String> locations(TextRecord display) {
    return display.locations().size() == display.members().size()
        ? Layout.locationColumn(display.locations())
        : Collections.nCopies(display.members().size(), null);
  }

  /**
   * Returns each leg's recommended navaid coordinates, or empty strings when they were not looked up.
   */
  private static List<String> navaidLocations(TextRecord display) {
    return display.navaidLocations().size() == display.members().size()
        ? display.navaidLocations()
        : Collections.nCopies(display.members().size(), "");
  }

  private static void airway(StringBuilder result, List<ArincRecord> legs, List<String> locations,
      List<String> navaidLocations) {
    ArincRecord first = legs.get(0);
    header(
        result,
        text(first, "routeIdentifier"),
        legs.size() + (legs.size() == 1 ? " fix" : " fixes")
            + (text(first, "customerAreaCode").isEmpty() ? "" : " in " + text(first, "customerAreaCode"))
    );
    line(result, joined(
        " | ",
        labelled("Route type", text(first, "routeType")),
        labelled("Level", text(first, "level"))
    ));

    for (int i = 0; i < legs.size(); i++) {
      ArincRecord leg = legs.get(i);
      line(result, legAt(
          sequence(raw(leg, "sequenceNumber"), 4),
          null,
          pad(text(leg, "fixIdentifier"), 5) + " " + pad(text(leg, "fixIcaoRegion"), 2),
          locations.get(i),
          tag("crs", text(leg, "outboundMagneticCourse"), "°"),
          distance(leg),
          tag("min", text(leg, "minAltitude1"), "ft"),
          tag("max", text(leg, "maxAltitude"), "ft"),
          tag("dir", text(leg, "directionRestriction"), ""),
          navaid(leg, navaidLocations.get(i))
      ));
    }
  }

  private static void procedure(StringBuilder result, List<ArincRecord> legs, List<String> locations,
      List<String> navaidLocations) {
    ArincRecord first = legs.get(0);
    String type = switch (raw(first, "subSectionCode")) {
      case "D" -> "SID";
      case "E" -> "STAR";
      case "F" -> "Approach";
      default -> "Procedure";
    };
    header(
        result,
        text(first, "airportIdentifier") + " " + text(first, "sidStarIdentifier"),
        type + " (" + legs.size() + (legs.size() == 1 ? " leg)" : " legs)")
    );
    String transition = null;
    for (int i = 0; i < legs.size(); i++) {
      ArincRecord leg = legs.get(i);
      String current = transitionKey(leg);
      if (!current.equals(transition)) {
        transition = current;
        int end = i;
        while (end < legs.size() && transitionKey(legs.get(end)).equals(current)) {
          end++;
        }
        String name = text(leg, "transitionIdentifier");
        line(result, joined(
            " | ",
            (name.isEmpty() ? "Common route" : "Transition " + name)
                + " (route type " + missing(text(leg, "routeType")) + ")",
            labelled("Aircraft", aircraft(raw(leg, AIRCRAFT))),
            labelled("MSA center", msaCenters(legs.subList(i, end)))
        ));
      }
      line(result, legAt(
          sequence(raw(leg, "sequenceNumber"), 3),
          text(leg, "pathTerm"),
          text(leg, "fixIdentifier"),
          locations.get(i),
          tag("turn", text(leg, "turnDirection"), ""),
          tag("crs", text(leg, "outboundMagneticCourse"), "°"),
          distance(leg),
          altitude(leg),
          speed(leg),
          tag("vpa", text(leg, "verticalAngle"), "°"),
          tag("arc", text(leg, "arcRadius"), "NM"),
          tag("center", isArc(leg) ? text(leg, "centerFixIdentifier") : "", ""),
          navaid(leg, navaidLocations.get(i))
      ));
    }
  }

  /**
   * Column 26 of procedure legs in ARINC 424-20 and later. It is read raw so that a letter outside a supplement's list
   * still separates and labels its transitions.
   */
  private static final String AIRCRAFT = "procedureDesignAircraftCategoryOrType";

  /**
   * Identifies a transition. One transition can be coded several times, once for each aircraft category or type it was
   * designed for, and each coding is its own transition.
   */
  private static String transitionKey(ArincRecord leg) {
    return text(leg, "routeType") + "|" + text(leg, "transitionIdentifier") + "|" + raw(leg, AIRCRAFT);
  }

  /**
   * Describes a procedure design aircraft category or type (ARINC 424 5.301), e.g. {@code F (categories A, B)}. Letters
   * without a known meaning are shown as they are.
   */
  static String aircraft(String code) {
    String meaning = switch (code) {
      case "A", "B", "C", "D", "E" -> "category " + code;
      case "F" -> "categories A, B";
      case "G" -> "categories C, D";
      case "H" -> "helicopters";
      case "I" -> "categories A, B, C";
      case "J" -> "categories A, B, C, D";
      case "K" -> "categories A, B, C, D, E";
      case "L" -> "categories D, E";
      case "M" -> "categories B, C";
      case "N" -> "categories C, D, E";
      case "O" -> "categories B, C, D, E";
      case "P" -> "any type";
      case "Q" -> "turbojets and turboprops";
      case "R" -> "turbojets";
      case "S" -> "turboprops";
      case "T" -> "props";
      case "U" -> "turboprops and props";
      case "V" -> "non-turbojets";
      case "W" -> "jets";
      case "X" -> "non-jets";
      case "Y" -> "pistons";
      default -> "";
    };
    return meaning.isEmpty() ? code : code + " (" + meaning + ")";
  }

  /**
   * The minimum sector altitudes a transition's legs refer to, each as its center fix with the multiple code (column
   * 112) that tells apart several MSAs about one center, e.g. {@code LGA (B)}. A transition can refer to more than one.
   */
  private static String msaCenters(List<ArincRecord> legs) {
    return legs.stream()
        .filter(leg -> !isArc(leg))
        .filter(leg -> !text(leg, "centerFixIdentifier").isEmpty())
        .map(leg -> {
          String code = raw(leg, "multiCd");
          return text(leg, "centerFixIdentifier") + (code.isEmpty() ? "" : " (" + code + ")");
        })
        .distinct()
        .collect(Collectors.joining(", "));
  }

  /**
   * Whether a leg is an RF leg, whose center fix is the center of its arc. On other procedure legs the center fix field
   * holds the fix the transition's minimum sector altitude is based on, which belongs to the transition rather than the
   * leg that carries it.
   */
  private static boolean isArc(ArincRecord leg) {
    return text(leg, "pathTerm").equals("RF");
  }

  private static String altitude(ArincRecord leg) {
    String first = text(leg, "minAltitude1");
    if (first.isEmpty()) {
      return "";
    }
    String second = text(leg, "minAltitude2");
    return "alt " + text(leg, "altitudeDescription") + first + (second.isEmpty() ? "" : "/" + second);
  }

  private static String speed(ArincRecord leg) {
    String speed = text(leg, "speedLimit");
    return speed.isEmpty() ? "" : "spd " + text(leg, "speedLimitDescription") + speed + " kt";
  }

  private static String navaid(ArincRecord leg, String location) {
    return Layout.navaid(text(leg, "recommendedNavaidIdentifier"), text(leg, "theta"), text(leg, "rho"), location);
  }

  /**
   * Formats a route or hold distance stored in tenths of a nautical mile, or tenths of a minute when prefixed with {@code T}.
   */
  private static String distance(ArincRecord leg) {
    String value = raw(leg, "routeHoldDistanceTime");
    if (value.isEmpty()) {
      return "";
    }
    boolean time = value.startsWith("T");
    String digits = time ? value.substring(1) : value;
    if (!digits.chars().allMatch(Character::isDigit) || digits.isEmpty()) {
      return "dist " + value;
    }
    return (time ? "time " : "dist ") + number(Integer.parseInt(digits) / 10.0) + (time ? " min" : " NM");
  }

  /**
   * Shows a controlled or restrictive airspace with its boundary. Names and altitude limits can be given on the first
   * record only, so the first present value is shown; a later record whose limits differ shows its own.
   */
  private static void airspace(StringBuilder result, TextRecord display) {
    List<ArincRecord> records = display.members();
    ArincRecord first = records.get(0);
    boolean controlled = display.selection().label().equals("ControlledAirspaceLeg");
    String multiple = text(first, "multipleCode");
    header(
        result,
        text(first, controlled ? "airspaceCenter" : "restrictiveAirspaceDesignation")
            + (multiple.isEmpty() ? "" : " (" + multiple + ")"),
        firstText(records, controlled ? "controlledAirspaceName" : "restrictiveAirspaceName")
    );
    line(result, joined(
        " | ",
        "Type: " + missing(controlled ? Layout.controlledType(raw(first, "airspaceType"))
            : Layout.restrictiveType(raw(first, "restrictiveType"))),
        labelled("Class", text(first, "airspaceClassification")),
        labelled("ICAO region", text(first, "icaoRegion")),
        labelled("Level", Layout.level(raw(first, "level"))),
        labelled("RNP", text(first, "rnp")),
        labelled("Time code", text(first, "timeCode")),
        labelled("NOTAM", text(first, "notam"))
    ));
    if (controlled && !text(first, "airspaceCenter").isEmpty()) {
      // A center can be a FIR or UIR (section UF), which has no single location.
      boolean region = (raw(first, "sectionCode2") + raw(first, "subSectionCode2")).equals("UF");
      line(result, "Center: " + text(first, "airspaceCenter") + (region ? " (FIR/UIR)" : "")
          + (display.center().isEmpty() ? "" : " @ " + display.center()));
    }

    String altitude = records.stream().map(ArincTextSummary::range).filter(range -> !range.isEmpty()).findFirst()
        .orElse("");
    line(result, labelled("Altitude", altitude));
    Layout.segments(result, records.stream()
        .map(record -> segment(record, "latitude", "longitude",
            range(record).isEmpty() || range(record).equals(altitude) ? "" : "alt " + range(record)))
        .toList());
  }

  /**
   * Shows a FIR, UIR or both with its boundary, and on each segment the FIR or UIR on its other side.
   */
  private static void firUir(StringBuilder result, List<ArincRecord> records) {
    ArincRecord first = records.get(0);
    header(result, text(first, "firUirIdentifier"), firstText(records, "firUirName"));
    String speed = raw(first, "reportingUnitsSpeed");
    String altitude = raw(first, "reportingUnitsAltitude");
    line(result, joined(
        " | ",
        "Type: " + missing(Layout.firUirType(raw(first, "firUirIndicator"))),
        labelled("Address", text(first, "firUirAddress")),
        labelled("Entry report", Layout.yesNo(text(first, "firUirEntryReport"))),
        labelled("Reporting units", joined(", ", tag("speed", speed, ""), tag("altitude", altitude, ""))),
        labelled("Cruise table", text(first, "cruiseTableIndicator"))
    ));
    line(result, joined(
        " | ",
        labelled("FIR upper limit", firstRaw(records, "firUpperLimit")),
        labelled("UIR", Layout.range(firstRaw(records, "uirLowerLimit"), firstRaw(records, "uirUpperLimit")))
    ));
    Layout.segments(result, records.stream()
        .map(record -> segment(record, "firUirLatitude", "firUirLongitude", joined(
            "  ",
            tag("adjacent FIR", text(record, "adjacentFirIdentifier"), ""),
            tag("adjacent UIR", text(record, "adjacentUirIdentifier"), ""))))
        .toList());
  }

  private static Layout.Segment segment(ArincRecord record, String latitude, String longitude, String note) {
    return new Layout.Segment(
        sequence(raw(record, "sequenceNumber"), 4),
        raw(record, "boundaryVia"),
        present(coordinates(record, latitude, longitude)),
        present(coordinates(record, "arcOriginLatitude", "arcOriginLongitude")),
        text(record, "arcDistance"),
        text(record, "arcBearing"),
        note
    );
  }

  /**
   * A record's altitude limits, e.g. {@code GND to 7000 ft MSL}, or an empty string if it gives none.
   */
  private static String range(ArincRecord record) {
    return Layout.range(
        Layout.limit(raw(record, "lowerLimit"), indicator(raw(record, "lowerIndicator"))),
        Layout.limit(raw(record, "upperLimit"), indicator(raw(record, "upperIndicator"))));
  }

  private static String indicator(String code) {
    return switch (code) {
      case "M" -> "MSL";
      case "A" -> "AGL";
      default -> code;
    };
  }

  private static String firstText(List<ArincRecord> records, String field) {
    return records.stream().map(record -> text(record, field)).filter(value -> !value.isEmpty()).findFirst().orElse("");
  }

  private static String firstRaw(List<ArincRecord> records, String field) {
    return records.stream().map(record -> raw(record, field)).filter(value -> !value.isEmpty()).findFirst().orElse("");
  }

  private static String present(String coordinates) {
    return coordinates.equals("-") ? "" : coordinates;
  }

  private static void generic(StringBuilder result, TextRecord display) {
    ArincRecord record = display.head();
    List<String> identifiers = ArincTextReader.identifiers(display.selection(), record);
    String name = display.selection().spec().recordFields().stream()
        .map(RecordField::fieldName)
        .filter(field -> field.endsWith("Name") || field.endsWith("NameDescription"))
        .map(field -> text(record, field))
        .filter(value -> !value.isEmpty())
        .findFirst()
        .orElse("");
    String heading = String.join(" ", identifiers.stream().filter(value -> !value.contains("/")).distinct().toList());
    header(result, heading.isEmpty() ? display.selection().label() : heading, name);

    List<String> fields = new ArrayList<>();
    for (RecordField<?> field : display.selection().spec().recordFields()) {
      String fieldName = field.fieldName();
      String lower = fieldName.toLowerCase(Locale.ROOT);
      if (BOILERPLATE.contains(fieldName) || lower.startsWith("blank") || lower.startsWith("reserved")
          || lower.startsWith("spacing")) {
        continue;
      }

      String value = text(record, fieldName);
      String rawValue = raw(record, fieldName);
      if (value.isEmpty() && !rawValue.isEmpty()) {
        value = RecordSummary.clean(rawValue) + " (unparsed)";
      }
      if (!value.isEmpty()) {
        fields.add(fieldName + "=" + value);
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

  private static Optional<Object> value(ArincRecord record, String field) {
    try {
      return record.optionalField(field);
    } catch (RuntimeException e) {
      // Blank and reserved field specs cannot be parsed; a viewer treats them, and any other undecodable field, as absent.
      return Optional.empty();
    }
  }

  /**
   * Returns the parsed field for display, or an empty string when the field is absent, blank or cannot be parsed.
   */
  private static String text(ArincRecord record, String field) {
    return value(record, field)
        .map(value -> value instanceof Double number ? number(number) : value.toString())
        .map(RecordSummary::clean)
        .orElse("");
  }

  private static String coordinates(ArincRecord record, String latitude, String longitude) {
    Optional<Object> lat = value(record, latitude);
    Optional<Object> lon = value(record, longitude);
    if (lat.isEmpty() || lon.isEmpty() || !(lat.get() instanceof Double y) || !(lon.get() instanceof Double x)) {
      return "-";
    }
    return String.format(Locale.ROOT, "%.6f, %.6f", y, x);
  }

  private static String variation(ArincRecord record, String field) {
    return value(record, field)
        .filter(Double.class::isInstance)
        .map(Double.class::cast)
        .map(degrees -> Layout.variation(degrees, degrees < 0 ? "W" : "E"))
        .orElse("");
  }

  private static String unit(ArincRecord record, String field, String unit) {
    String value = text(record, field);
    return value.isEmpty() ? "-" : value + (unit.equals("°") ? unit : " " + unit);
  }

  private static String labelled(String label, String value) {
    return value.isEmpty() ? "" : label + ": " + value;
  }

  private static String labelled(String label, String value, String unit) {
    if (value.isEmpty()) {
      return "";
    }
    return label + ": " + value + (unit.equals("°") ? unit : " " + unit);
  }
}
