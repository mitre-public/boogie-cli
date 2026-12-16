package org.mitre.boogie.cli;

import static java.util.Map.entry;
import static java.util.Objects.requireNonNull;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import org.mitre.tdp.boogie.arinc.ArincRecord;
import org.mitre.tdp.boogie.arinc.ArincRecordParser;
import org.mitre.tdp.boogie.arinc.ArincVersion;
import org.mitre.tdp.boogie.arinc.RecordField;
import org.mitre.tdp.boogie.arinc.RecordSpec;

/**
 * Streams fixed-width ARINC 424 lines, parsing only the selected record class with the chosen version's record specs.
 * <p>
 * Airway and procedure legs and airspace boundary records are grouped in file order. An airway's end-of-segment
 * waypoint closes its group even if the next leg has the same route identifier.
 */
final class ArincTextReader {

  /**
   * Defines how records of a class are grouped for display.
   */
  enum Kind {
    SINGLE,
    AIRPORT,
    AIRWAY,
    PROCEDURE,
    AIRSPACE
  }

  /**
   * A requested record class resolved against the {@link RecordSpec}s for one {@link ArincVersion}.
   */
  record Selection(String label, Kind kind, RecordSpec spec, String procedureSubsections) {
  }

  /**
   * Records grouped for display: a single record, an airport with its runways and procedure names by subsection, the legs
   * of one airway or procedure, or the boundary records of one airspace, in file order. {@code locations} and
   * {@code navaidLocations} hold the coordinates of each leg's fix and recommended navaid, or an empty string where unknown,
   * and are empty for other records. {@code center} holds the coordinates of a controlled airspace's center, or an empty
   * string.
   */
  record TextRecord(Selection selection, ArincRecord head, List<ArincRecord> members, Map<Character, Set<String>> procedures,
      List<String> locations, List<String> navaidLocations, String center) {

    TextRecord(Selection selection, ArincRecord head, List<ArincRecord> members, Map<Character, Set<String>> procedures) {
      this(selection, head, members, procedures, List.of(), List.of(), "");
    }
  }

  /**
   * Indicates the requested record class is not defined by the chosen {@link ArincVersion}. Reported as a usage error.
   */
  static final class UnknownClassException extends IllegalArgumentException {

    UnknownClassException(String message) {
      super(message);
    }
  }

  /**
   * Record classes with tailored text views, in the order shown by {@code --list-records}.
   */
  static final List<String> PROFILES = List.of(
      "Airport",
      "Runway",
      "Waypoint",
      "Heliport",
      "Ndb",
      "VhfNavaid",
      "Airway",
      "Sid",
      "Star",
      "Approach",
      "Procedure",
      "HoldingPattern",
      "ControlledAirspace",
      "RestrictiveAirspace",
      "FirUir"
  );

  private static final Map<String, String> ALIASES = Map.ofEntries(
      entry("ndb", "NdbNavaid"),
      entry("vor", "VhfNavaid"),
      entry("airway", "AirwayLeg"),
      entry("localizer", "LocalizerGlideSlope"),
      entry("ils", "LocalizerGlideSlope"),
      entry("gls", "GnssLandingSystem"),
      entry("header", "Header01"),
      entry("sid", "ProcedureLeg"),
      entry("star", "ProcedureLeg"),
      entry("approach", "ProcedureLeg"),
      entry("procedure", "ProcedureLeg")
  );

  private static final List<String> IDENTIFIER_EXCLUSIONS = List.of(
      "recommended",
      "supporting",
      "center",
      "secondary",
      "dme",
      "ilsmlsgls",
      "adjacent"
  );

  private ArincTextReader() {
  }

  /**
   * Resolves a record class name against the chosen {@link ArincVersion}.
   *
   * @throws UnknownClassException if the class is unavailable, with a message listing the available classes
   */
  static Selection select(ArincVersion version, String requested) {
    String key = requested.toLowerCase(Locale.ROOT);
    String wanted = ALIASES.getOrDefault(key, requested);
    RecordSpec spec = findSpec(version, wanted)
        .orElseThrow(() -> new UnknownClassException(
            "ARINC " + version + " has no " + RecordSummary.clean(requested) + " records; choose from "
                + String.join(", ", classes(version)) + "."
        ));

    String name = specName(spec);
    Kind kind = switch (name) {
      case "Airport" -> Kind.AIRPORT;
      case "AirwayLeg" -> Kind.AIRWAY;
      case "ProcedureLeg" -> Kind.PROCEDURE;
      case "ControlledAirspaceLeg", "RestrictiveAirspaceLeg", "FirUirLeg" -> Kind.AIRSPACE;
      default -> Kind.SINGLE;
    };
    String subsections = switch (key) {
      case "sid" -> "D";
      case "star" -> "E";
      case "approach" -> "F";
      default -> "DEF";
    };
    return new Selection(name, kind, spec, subsections);
  }

  /**
   * Returns the classes accepted for a version, with tailored views first followed by the remaining spec names.
   */
  static List<String> classes(ArincVersion version) {
    List<String> result = new ArrayList<>();
    for (String profile : PROFILES) {
      if (findSpec(version, ALIASES.getOrDefault(profile.toLowerCase(Locale.ROOT), profile)).isPresent()) {
        result.add(profile);
      }
    }

    version.specs().stream()
        .map(ArincTextReader::displayName)
        .filter(name -> result.stream().noneMatch(name::equalsIgnoreCase))
        .filter(name -> !name.equals("AirwayLeg") && !name.equals("ProcedureLeg") && !name.equals("NdbNavaid"))
        .forEach(result::add);
    return result;
  }

  /**
   * Calls the consumer for each selected group of records in file order. Returning {@code false} from the consumer stops
   * reading. The caller owns the source stream.
   *
   * @return the number of lines of the selected class that were too short or too long to parse
   */
  static int read(InputStream source, ArincVersion version, Selection selection, String identifier,
      Predicate<TextRecord> consumer) throws IOException {
    return read(source, null, version, selection, identifier, consumer);
  }

  /**
   * Reads like {@link #read(InputStream, ArincVersion, Selection, String, Predicate)}. When {@code fixSource} opens the
   * same input again, airways and procedures first index every fix and navaid from it, so each group is shown as soon as
   * it ends; otherwise groups wait for fixes that follow them in {@code source}.
   *
   * @param fixSource opens the input again, or {@code null} for input that can be read only once
   */
  static int read(InputStream source, Opener fixSource, ArincVersion version, Selection selection, String identifier,
      Predicate<TextRecord> consumer) throws IOException {
    requireNonNull(consumer, "consumer");

    BufferedReader reader = new BufferedReader(new InputStreamReader(source, StandardCharsets.ISO_8859_1));
    ArincRecordParser parser = ArincRecordParser.standard(selection.spec());
    return switch (selection.kind()) {
      case SINGLE -> readSingle(reader, parser, selection, identifier, consumer);
      case AIRWAY, PROCEDURE -> readGroups(reader, parser, version, selection, identifier, consumer,
          fixSource == null ? null : index(fixSource, version));
      // Only controlled airspaces name a fix, their center; other airspaces need no index, so an empty one is complete.
      case AIRSPACE -> readGroups(reader, parser, version, selection, identifier, consumer,
          !hasCenter(selection) ? new ArincFixIndex(version) : fixSource == null ? null : index(fixSource, version));
      case AIRPORT -> readAirports(reader, parser, version, selection, identifier, consumer);
    };
  }

  /**
   * Opens an input stream, e.g. a file decompressed as it was the first time.
   */
  @FunctionalInterface
  interface Opener {
    InputStream open() throws IOException;
  }

  private static ArincFixIndex index(Opener fixSource, ArincVersion version) throws IOException {
    ArincFixIndex fixes = new ArincFixIndex(version);
    try (BufferedReader reader = new BufferedReader(
        new InputStreamReader(fixSource.open(), StandardCharsets.ISO_8859_1), 1 << 16)) {
      String line;
      while ((line = reader.readLine()) != null) {
        fixes.accept(line);
      }
    }
    return fixes;
  }

  private static int readSingle(BufferedReader reader, ArincRecordParser parser, Selection selection, String identifier,
      Predicate<TextRecord> consumer) throws IOException {
    int malformed = 0;
    String line;
    while ((line = reader.readLine()) != null) {
      if (!selection.spec().matchesRecord(line)) {
        continue;
      }

      Optional<ArincRecord> parsed = parse(parser, line);
      if (parsed.isEmpty()) {
        malformed++;
      } else if (matches(selection, parsed.get(), identifier)
          && !consumer.test(new TextRecord(selection, parsed.get(), List.of(), Map.of()))) {
        break;
      }
    }
    return malformed;
  }

  private static boolean hasCenter(Selection selection) {
    return selection.label().equals("ControlledAirspaceLeg");
  }

  /**
   * Streams airway or procedure legs grouped by route, with the coordinates of each leg's fix and recommended navaid, or
   * airspace boundary records grouped by airspace, with the coordinates of a controlled airspace's center.
   *
   * <p>With an {@code indexed} set of fixes from a first pass over the input, each group is shown as soon as it ends.
   * Otherwise fixes and navaids are indexed from the same stream, and a group is shown once every fix and navaid it names
   * has been read: an airport's runways and localizers follow its procedures, and files sorted by customer area can list
   * a procedure before the enroute waypoints of another area. Until then the group is held, along with any matching
   * groups after it, so output stays in file order. Groups still unresolved at the end of the input are shown without the
   * missing coordinates.
   */
  private static int readGroups(BufferedReader reader, ArincRecordParser parser, ArincVersion version, Selection selection,
      String identifier, Predicate<TextRecord> consumer, ArincFixIndex indexed) throws IOException {
    boolean complete = indexed != null;
    ArincFixIndex fixes = complete ? indexed : new ArincFixIndex(version);
    Deque<List<ArincRecord>> pending = new ArrayDeque<>();
    String lastBlock = null;
    int malformed = 0;
    List<ArincRecord> group = new ArrayList<>();
    String groupKey = null;
    String line;
    while ((line = reader.readLine()) != null) {
      if (!complete) {
        fixes.accept(line);
      }
      // Records arrive in blocks (an airport's records, a section); held groups are rechecked as each block ends.
      String block = block(line);
      if (!block.equals(lastBlock)) {
        lastBlock = block;
        if (!drain(selection, pending, fixes, consumer, false)) {
          return malformed;
        }
      }
      if (!selection.spec().matchesRecord(line)
          || (selection.kind() == Kind.PROCEDURE && selection.procedureSubsections().indexOf(line.charAt(12)) < 0)) {
        continue;
      }

      Optional<ArincRecord> parsed = parse(parser, line);
      if (parsed.isEmpty()) {
        malformed++;
        continue;
      }

      ArincRecord record = parsed.get();
      String key = groupKey(selection, record);
      boolean queued = false;
      if (!key.equals(groupKey)) {
        queued = queueMatchingGroup(selection, identifier, group, pending);
        group = new ArrayList<>();
        groupKey = key;
      }
      group.add(record);
      if (selection.kind() == Kind.AIRWAY && endsContinuousRoute(record)) {
        queued |= queueMatchingGroup(selection, identifier, group, pending);
        group = new ArrayList<>();
      }
      if (queued && !drain(selection, pending, fixes, consumer, complete)) {
        return malformed;
      }
    }
    queueMatchingGroup(selection, identifier, group, pending);
    drain(selection, pending, fixes, consumer, true);
    return malformed;
  }

  private static boolean endsContinuousRoute(ArincRecord leg) {
    // ARINC 424 field 5.17 uses position 2 for the end-of-segment code.
    return leg.<String>optionalField("waypointDescription").filter(description -> description.charAt(1) == 'E')
        .isPresent();
  }

  private static boolean queueMatchingGroup(Selection selection, String identifier, List<ArincRecord> group,
      Deque<List<ArincRecord>> pending) {
    return !group.isEmpty() && matches(selection, group.get(0), identifier) && pending.offer(group);
  }

  /**
   * Shows held groups in order while each has all its coordinates, or all of them at the end of the input.
   *
   * @return {@code false} if the consumer asked to stop
   */
  private static boolean drain(Selection selection, Deque<List<ArincRecord>> pending, ArincFixIndex fixes,
      Predicate<TextRecord> consumer, boolean end) {
    while (!pending.isEmpty()) {
      TextRecord record = withLocations(selection, pending.peek(), fixes, end);
      if (!end && !resolved(record)) {
        return true;
      }
      pending.poll();
      if (!consumer.test(record)) {
        pending.clear();
        return false;
      }
    }
    return true;
  }

  /**
   * Returns whether every fix and recommended navaid named by the record's legs has coordinates.
   */
  private static boolean resolved(TextRecord record) {
    if (record.selection().kind() == Kind.AIRSPACE) {
      return raw(record.head(), "airspaceCenter").isEmpty() || !record.center().isEmpty();
    }
    for (int i = 0; i < record.members().size(); i++) {
      ArincRecord leg = record.members().get(i);
      if ((!raw(leg, "fixIdentifier").isEmpty() && record.locations().get(i).isEmpty())
          || (!raw(leg, "recommendedNavaidIdentifier").isEmpty() && record.navaidLocations().get(i).isEmpty())) {
        return false;
      }
    }
    return true;
  }

  /**
   * Looks up the coordinates of each leg's fix and navaid; {@code complete} when every fix has been indexed.
   */
  private static TextRecord withLocations(Selection selection, List<ArincRecord> group, ArincFixIndex fixes,
      boolean complete) {
    if (selection.kind() == Kind.AIRSPACE) {
      return new TextRecord(selection, group.get(0), List.copyOf(group), Map.of(), List.of(), List.of(),
          hasCenter(selection) ? fixes.locateCenter(group.get(0), complete) : "");
    }
    return new TextRecord(selection, group.get(0), List.copyOf(group), Map.of(),
        group.stream().map(leg -> fixes.locate(leg, complete)).toList(),
        group.stream().map(leg -> fixes.locateNavaid(leg, complete)).toList(), "");
  }

  /**
   * Identifies the airport or heliport whose records a line belongs to, e.g. {@code PKBOSK6}, or its area and section
   * otherwise, e.g. {@code USAE}.
   */
  private static String block(String line) {
    if (line.length() < 13) {
      return "";
    }
    char section = line.charAt(4);
    return section == 'P' || section == 'H'
        ? line.substring(1, 5) + line.substring(6, 10).strip() + line.substring(10, 12).strip()
        : line.substring(1, 5);
  }

  /**
   * Buffers airports until the end of input because their runway and procedure records follow them.
   *
   * <p>Only airports matching the identifier are retained, along with runways and procedure names for every airport.
   */
  private static int readAirports(BufferedReader reader, ArincRecordParser parser, ArincVersion version, Selection selection,
      String identifier, Predicate<TextRecord> consumer) throws IOException {
    RecordSpec runwaySpec = findSpec(version, "Runway").orElse(null);
    RecordSpec procedureSpec = findSpec(version, "ProcedureLeg").orElse(null);
    ArincRecordParser runwayParser = runwaySpec == null ? null : ArincRecordParser.standard(runwaySpec);
    ArincRecordParser procedureParser = procedureSpec == null ? null : ArincRecordParser.standard(procedureSpec);

    List<ArincRecord> airports = new ArrayList<>();
    Map<String, List<ArincRecord>> runways = new LinkedHashMap<>();
    Map<String, Map<Character, Set<String>>> procedures = new LinkedHashMap<>();
    int malformed = 0;
    String line;
    while ((line = reader.readLine()) != null) {
      if (selection.spec().matchesRecord(line)) {
        Optional<ArincRecord> parsed = parse(parser, line);
        if (parsed.isEmpty()) {
          malformed++;
        } else if (matches(selection, parsed.get(), identifier)) {
          airports.add(parsed.get());
        }
      } else if (runwaySpec != null && runwaySpec.matchesRecord(line)) {
        parse(runwayParser, line)
            .ifPresent(runway -> runways
                .computeIfAbsent(airportKey(runway), k -> new ArrayList<>())
                .add(runway));
      } else if (procedureSpec != null && line.charAt(4) == 'P' && procedureSpec.matchesRecord(line)) {
        parse(procedureParser, line)
            .ifPresent(leg -> procedures
                .computeIfAbsent(airportKey(leg), k -> new TreeMap<>())
                .computeIfAbsent(raw(leg, "subSectionCode").charAt(0), k -> new TreeSet<>())
                .add(raw(leg, "sidStarIdentifier")));
      }
    }

    for (ArincRecord airport : airports) {
      String key = airportKey(airport);
      if (!consumer.test(new TextRecord(selection, airport, runways.getOrDefault(key, List.of()),
          procedures.getOrDefault(key, Map.of())))) {
        break;
      }
    }
    return malformed;
  }

  private static Optional<ArincRecord> parse(ArincRecordParser parser, String line) {
    try {
      return parser.parse(line);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static boolean matches(Selection selection, ArincRecord record, String identifier) {
    return identifier == null || identifiers(selection, record).stream().anyMatch(identifier::equalsIgnoreCase);
  }

  /**
   * Returns the values matched by {@code -i}: the record's own identifier, its airport where it has one, and
   * {@code AIRPORT/IDENTIFIER}.
   *
   * <p>Generic views use the first value as their heading.
   */
  static List<String> identifiers(Selection selection, ArincRecord record) {
    List<String> fields = switch (selection.kind()) {
      case AIRPORT -> List.of("airportIdentifier", "iataDesignator");
      case AIRWAY -> List.of("routeIdentifier");
      case PROCEDURE -> List.of("sidStarIdentifier", "airportIdentifier");
      case SINGLE, AIRSPACE -> selection.spec().recordFields().stream()
          .map(RecordField::fieldName)
          .filter(ArincTextReader::isIdentifierField)
          .toList();
    };
    List<String> values = new ArrayList<>(fields.stream()
        .map(field -> raw(record, field))
        .filter(value -> !value.isEmpty())
        .toList());

    // Qualified forms such as KBOS/I04R or KBOS/RW04R select one record among airports that share an identifier.
    String airport = raw(record, "airportIdentifier");
    if (!airport.isEmpty() && selection.kind() != Kind.AIRPORT) {
      List.copyOf(values).stream()
          .filter(value -> !value.equals(airport))
          .forEach(value -> values.add(airport + "/" + value));
    }

    // Restrictive airspaces are often named with their type, e.g. R2508 or R-2508 for restricted area 2508.
    String designation = raw(record, "restrictiveAirspaceDesignation");
    String type = raw(record, "restrictiveType");
    if (!designation.isEmpty() && Character.isDigit(designation.charAt(0)) && !type.isEmpty()) {
      values.add(type + designation);
      values.add(type + "-" + designation);
    }
    return values;
  }

  private static boolean isIdentifierField(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    return (lower.endsWith("identifier") || lower.endsWith("designation") || lower.equals("airspacecenter"))
        && IDENTIFIER_EXCLUSIONS.stream().noneMatch(lower::startsWith);
  }

  private static String groupKey(Selection selection, ArincRecord record) {
    if (selection.kind() == Kind.AIRWAY) {
      return raw(record, "customerAreaCode") + "|" + raw(record, "routeIdentifier");
    }
    if (selection.kind() == Kind.AIRSPACE) {
      // The fields Boogie's airspace assemblers group by; names can be given on the first record only.
      return String.join("|", raw(record, "customerAreaCode"), raw(record, "icaoRegion"),
          raw(record, "airspaceCenter"), raw(record, "airspaceType"), raw(record, "airspaceClassification"),
          raw(record, "restrictiveAirspaceDesignation"), raw(record, "restrictiveType"), raw(record, "multipleCode"),
          raw(record, "firUirIdentifier"), raw(record, "firUirAddress"), raw(record, "firUirIndicator"));
    }
    return airportKey(record) + "|" + raw(record, "subSectionCode") + "|" + raw(record, "sidStarIdentifier");
  }

  private static String airportKey(ArincRecord record) {
    return raw(record, "airportIdentifier") + "|" + raw(record, "airportIcaoRegion");
  }

  /**
   * Returns the stripped fixed-width text of a field, or an empty string if the spec has no such field.
   */
  static String raw(ArincRecord record, String field) {
    return record.specForField(field).isPresent() ? record.rawField(field).strip() : "";
  }

  private static Optional<RecordSpec> findSpec(ArincVersion version, String name) {
    return version.specs().stream()
        .filter(spec -> specName(spec).equalsIgnoreCase(name) || displayName(spec).equalsIgnoreCase(name))
        .findFirst();
  }

  private static String specName(RecordSpec spec) {
    String simple = spec.getClass().getSimpleName();
    return simple.endsWith("Spec") ? simple.substring(0, simple.length() - 4) : simple;
  }

  /**
   * Returns the spec name without a trailing {@code Leg}, e.g. {@code FirUir} for {@code FirUirLegSpec}.
   */
  private static String displayName(RecordSpec spec) {
    String name = specName(spec);
    return name.endsWith("Leg") && !name.equals("AirwayLeg") && !name.equals("ProcedureLeg")
        ? name.substring(0, name.length() - 3) : name;
  }
}
