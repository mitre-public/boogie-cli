package org.mitre.boogie.cli;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Formatting shared by the XML and fixed-width text views, so that both formats print the same record the same way.
 */
final class Layout {

  private Layout() {
  }

  /**
   * Appends {@code identifier — name}, omitting a name that is empty or repeats the identifier.
   */
  static void header(StringBuilder result, String identifier, String name) {
    result.append(identifier.isBlank() ? "-" : identifier);
    if (!name.isEmpty() && !name.equals(identifier)) {
      result.append(" — ").append(name);
    }
  }

  /**
   * Appends an indented line, skipping blank text.
   */
  static void line(StringBuilder result, String text) {
    if (!text.isBlank()) {
      result.append(System.lineSeparator()).append("  ").append(text.stripTrailing());
    }
  }

  /**
   * Width of a {@link #location(double, double)} column, e.g. {@code -33.946111, -118.408056}.
   */
  static final int LOCATION_WIDTH = 23;

  /**
   * Formats one leg of a procedure or airway: sequence, path terminator and fix in fixed columns, then the present parts.
   */
  static String leg(String sequence, String pathTerminator, String fix, String... parts) {
    return legAt(sequence, pathTerminator, fix, null, parts);
  }

  /**
   * Formats a leg like {@link #leg(String, String, String, String...)}, with the fix's coordinates in a column after the
   * fix. A {@code null} location omits the column, for procedures and airways with no coordinates at all; an empty one
   * leaves it blank so the parts still line up.
   */
  static String legAt(String sequence, String pathTerminator, String fix, String location, String... parts) {
    return "  " + sequence + " " + (pathTerminator == null ? "" : pad(pathTerminator, 2) + " ") + pad(fix, 5)
        + (location == null ? "" : "  " + String.format(Locale.ROOT, "%-" + LOCATION_WIDTH + "s", location))
        + String.join("", Arrays.stream(parts)
            .filter(part -> !part.isEmpty())
            .map(part -> "  " + part)
            .toList());
  }

  /**
   * Formats a leg's recommended navaid, e.g. {@code nav IBOS 214.7°/16.9 NM @ 42.382214, -70.996719}: its identifier,
   * the bearing (theta) and distance (rho) from it to the fix, and its coordinates, each when present.
   */
  static String navaid(String identifier, String theta, String rho, String location) {
    if (identifier.isEmpty()) {
      return "";
    }
    return "nav " + identifier + (theta.isEmpty() ? "" : " " + theta + "°") + (rho.isEmpty() ? "" : "/" + rho + " NM")
        + (location == null || location.isEmpty() ? "" : " @ " + location);
  }

  /**
   * Formats a latitude and longitude in decimal degrees, rounded to six decimal places.
   */
  static String location(double latitude, double longitude) {
    return String.format(Locale.ROOT, "%.6f, %.6f", latitude, longitude);
  }

  /**
   * Returns the location column for a group of legs: {@code null} when none of them has coordinates, so the column is
   * omitted, otherwise each leg's location or an empty string.
   */
  static List<String> locationColumn(List<String> locations) {
    if (locations.stream().allMatch(location -> location == null || location.isEmpty())) {
      return Collections.nCopies(locations.size(), null);
    }
    return locations.stream().map(location -> location == null ? "" : location).toList();
  }

  /**
   * Formats a labelled value in a leg summary, e.g. {@code crs 214.7°} or {@code min 3000 ft}.
   */
  static String tag(String tag, String value, String unit) {
    return value.isEmpty() ? "" : tag + " " + value + (unit.isEmpty() || unit.equals("°") ? unit : " " + unit);
  }

  /**
   * Joins the non-empty values.
   */
  static String joined(String separator, String... values) {
    return String.join(separator, Arrays.stream(values).filter(value -> !value.isEmpty()).toList());
  }

  /**
   * Joins the non-empty values with commas, or returns {@code -} if there are none.
   */
  static String list(List<String> values) {
    List<String> present = values.stream().filter(value -> !value.isEmpty()).toList();
    return present.isEmpty() ? "-" : String.join(", ", present);
  }

  static String missing(String value) {
    return value.isEmpty() ? "-" : value;
  }

  static String pad(String value, int width) {
    return String.format(Locale.ROOT, "%-" + width + "s", value.isEmpty() ? "-" : value);
  }

  /**
   * Formats a zero-padded sequence number, keeping an unparseable source value visible.
   */
  static String sequence(String value, int width) {
    try {
      return String.format(Locale.ROOT, "%0" + width + "d", Integer.parseInt(value.strip()));
    } catch (NumberFormatException e) {
      return pad(value.strip(), width);
    }
  }

  /**
   * Formats a number with at most six decimal places and no trailing zeros, e.g. {@code 35} or {@code 214.7}.
   */
  static String number(double value) {
    if (!Double.isFinite(value)) {
      return "invalid";
    }
    return BigDecimal.valueOf(value)
        .setScale(6, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString();
  }

  /**
   * Formats numeric text like {@link #number(double)}, returning other text unchanged.
   */
  static String number(String value) {
    try {
      return number(Double.parseDouble(value));
    } catch (NumberFormatException e) {
      return value;
    }
  }

  /**
   * Formats a magnetic variation or declination, e.g. {@code 15° W}.
   */
  static String variation(double degrees, String hemisphere) {
    return number(Math.abs(degrees)) + "°" + (hemisphere.isEmpty() ? "" : " " + hemisphere);
  }

  /**
   * One record of an airspace boundary, as ARINC 424 codes it: the point the segment starts from, and for arcs and
   * circles their center (arc origin), radius in NM and the bearing from the center to the start point.
   *
   * @param via the boundary via code (5.118), e.g. {@code G} for a great circle or {@code RE} for a clockwise arc that
   *            ends the description and returns to its first point
   * @param note extra text for the segment, e.g. its own altitude limits or adjacent FIR; may be empty
   */
  record Segment(String sequence, String via, String location, String center, String radius, String bearing,
      String note) {
  }

  /**
   * Appends an airspace's boundary, one line per segment, e.g.
   * {@code 0020 R  clockwise arc  40.100000, -75.000000 → 40.000000, -75.000000  center 40.050000, -75.000000  radius 3 NM}.
   * A segment runs from its own point to the next segment's, and one that ends a description ({@code E}), or the last,
   * back to the first point of its description, so each line shows both ends.
   */
  static void segments(StringBuilder result, List<Segment> segments) {
    line(result, "Segments (" + segments.size() + ")" + (segments.isEmpty() ? ": -" : ":"));
    int start = 0;
    for (int i = 0; i < segments.size(); i++) {
      Segment segment = segments.get(i);
      boolean end = segment.via().endsWith("E");
      int next = end || i == segments.size() - 1 ? start : i + 1;
      String to = next == i ? "" : segments.get(next).location();
      String path = missing(segment.location()) + (to.isEmpty() ? "" : " → " + to);
      String center = "center " + missing(segment.center());
      String radius = tag("radius", segment.radius(), "NM");

      String text = "  " + segment.sequence() + " " + pad(segment.via(), 2) + " " + shape(segment.via())
          + switch (segment.via().isEmpty() ? ' ' : segment.via().charAt(0)) {
            case 'C' -> parts(center, radius);
            case 'L', 'R' -> parts(path, center, radius, tag("bearing", segment.bearing(), "°"));
            default -> parts(path);
          }
          + parts(segment.note());
      line(result, text);
      if (end) {
        start = i + 1;
      }
    }
  }

  /**
   * Names the shape of a boundary via code (5.118), e.g. {@code great circle} for {@code G} or {@code GE}.
   */
  static String shape(String via) {
    return switch (via.isEmpty() ? ' ' : via.charAt(0)) {
      case 'C' -> "circle";
      case 'G' -> "great circle";
      case 'H' -> "rhumb line";
      case 'L' -> "counterclockwise arc";
      case 'R' -> "clockwise arc";
      case 'E' -> "end";
      default -> via;
    };
  }

  /**
   * Formats an airspace altitude limit (5.121): feet with the unit indicator (5.133), e.g. {@code 7000 ft MSL}, or
   * {@code GND}, {@code FL180}, {@code UNLTD} and the like as they are.
   *
   * @param indicator {@code MSL}, {@code AGL} or empty
   */
  static String limit(String value, String indicator) {
    if (value.isEmpty() || !value.chars().allMatch(Character::isDigit)) {
      return value;
    }
    return Integer.parseInt(value) + " ft" + (indicator.isEmpty() ? "" : " " + indicator);
  }

  /**
   * Formats an altitude range, e.g. {@code GND to 7000 ft MSL}, or an empty string if neither limit is known.
   */
  static String range(String lower, String upper) {
    return lower.isEmpty() && upper.isEmpty() ? "" : missing(lower) + " to " + missing(upper);
  }

  /**
   * Describes an airspace level (5.19, or the XML {@code Level}).
   */
  static String level(String code) {
    return switch (code) {
      case "B", "AllAlt" -> "all altitudes";
      case "H", "HighAlt" -> "high";
      case "L", "LowAlt" -> "low";
      default -> code;
    };
  }

  /**
   * Shows a controlled airspace type as coded, with the name pilots and controllers use for it, e.g. {@code T (Class B)}
   * for ARINC 424 code T (5.213) or {@code TerminalControl (TMA)} for the XML {@code ControlledAirspaceType}.
   */
  static String controlledType(String code) {
    return named(code, switch (code) {
      case "A", "ClassC" -> "Class C";
      case "C", "Control", "ControlNonAirport" -> "CTA";
      case "M", "TerminalControl" -> "TMA";
      // In the US these are terminal radar service areas.
      case "R", "Radar" -> "TRSA/radar area";
      case "T", "ClassB" -> "Class B";
      // US Class D surface areas, and control zones elsewhere.
      case "Z" -> "Class D/CTR";
      case "ClassA" -> "Class A";
      case "ClassD" -> "Class D";
      case "ClassE" -> "Class E";
      case "ClassF" -> "Class F";
      case "ClassG" -> "Class G";
      case "ControlZone" -> "CTR";
      case "AirTrafficZone" -> "ATZ";
      case "AirportRadarServiceArea" -> "ARSA";
      case "TerminalRadarServiceArea" -> "TRSA";
      case "MilitaryAirTrafficZone" -> "MATZ";
      case "MilitaryControlZone" -> "MCTR";
      case "MilitaryTerminalArea" -> "military TMA";
      case "OceanicControlArea" -> "OCA";
      case "PositiveControlArea" -> "PCA";
      case "UpperControlAreaAirport", "UpperControlAreaNonairport" -> "UTA";
      case "RadioMandatoryZone" -> "RMZ";
      case "TransponderMandatoryZone" -> "TMZ";
      case "MandatoryBroadcastZone" -> "MBZ";
      case "ModeCArea" -> "Mode C veil";
      case "TrafficInfoArea" -> "TIA";
      case "TrafficInfoZone" -> "TIZ";
      case "SpecialRulesArea" -> "SRA";
      case "SpecialRulesZone" -> "SRZ";
      case "CommonFrequencyZone" -> "CFZ";
      case "FreeRouteAirspace" -> "FRA";
      default -> "";
    });
  }

  /**
   * Shows a restrictive airspace type as coded, with the name pilots use for it, e.g. {@code M (MOA)} for ARINC 424 code
   * M (5.128) or {@code MilitaryOps (MOA)} for the XML {@code RestrictiveAirspaceType}.
   */
  static String restrictiveType(String code) {
    return named(code, switch (code) {
      case "A", "Alert" -> "alert area";
      case "C", "Caution" -> "caution area";
      case "D", "Danger" -> "danger area";
      case "L", "LongTermTFR" -> "long-term TFR";
      case "M", "MilitaryOps" -> "MOA";
      case "N", "NationalSecurity" -> "national security area";
      case "P", "Prohibited" -> "prohibited area";
      case "R", "Restricted" -> "restricted area";
      case "T", "Training" -> "training area";
      case "W", "Warning" -> "warning area";
      case "U", "Unspecified" -> "unspecified";
      case "Glider" -> "gliding area";
      case "HangGlider" -> "hang gliding area";
      case "ParachuteJump" -> "parachute jump area";
      case "UltraLight" -> "ultralight area";
      default -> "";
    });
  }

  /**
   * The ARINC 424 code (5.128) of an XML {@code RestrictiveAirspaceType}, e.g. {@code R} for {@code Restricted}, or an
   * empty string for types text cannot code.
   */
  static String restrictiveCode(String type) {
    return switch (type) {
      case "Alert", "Caution", "Danger", "Prohibited", "Restricted", "Training", "Warning", "Unspecified" ->
          type.substring(0, 1);
      case "LongTermTFR" -> "L";
      case "MilitaryOps" -> "M";
      case "NationalSecurity" -> "N";
      default -> type.length() == 1 ? type : "";
    };
  }

  /**
   * Shows a FIR/UIR indicator as coded, with what it means, e.g. {@code B (FIR/UIR)} for ARINC 424 code B (5.117) or
   * {@code Combined (FIR/UIR)} for the XML {@code FirUirIndicator}.
   */
  static String firUirType(String code) {
    return named(code, switch (code) {
      case "F", "Fir" -> "FIR";
      case "U", "Uir" -> "UIR";
      case "B", "Combined" -> "FIR/UIR";
      default -> "";
    });
  }

  /**
   * Shows {@code true} and {@code false} as {@code yes} and {@code no}, and any other value as it is.
   */
  static String yesNo(String value) {
    return switch (value) {
      case "true" -> "yes";
      case "false" -> "no";
      default -> value;
    };
  }

  /**
   * Returns a code followed by its name in parentheses, or the code alone when it has no known name.
   */
  private static String named(String code, String name) {
    return name.isEmpty() || code.isEmpty() ? code : code + " (" + name + ")";
  }

  /**
   * Prefixes each non-empty part with two spaces.
   */
  private static String parts(String... values) {
    return String.join("", Arrays.stream(values)
        .filter(value -> !value.isEmpty())
        .map(value -> "  " + value)
        .toList());
  }
}
