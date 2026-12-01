package org.mitre.boogie.cli;

import static java.util.Map.entry;
import static java.util.Objects.requireNonNull;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import org.mitre.tdp.boogie.dafif.DafifRecordField;
import org.mitre.tdp.boogie.dafif.DafifRecordSpec;
import org.mitre.tdp.boogie.dafif.DafifRecordType;
import org.mitre.tdp.boogie.dafif.DafifVersion;

/**
 * Reads DAFIF 8.1 records from a {@link DafifSource}, joining the files a view needs, e.g. airports with their runways and procedures.
 * <p>
 * Each DAFIF file is tab-separated with a header line. Values are split by the field order of the {@link DafifRecordSpec}s
 * that {@code boogie-dafif} defines, without its per-field validation, so one malformed value does not hide a record.
 * Procedure legs, airway segments and airspace segments are grouped while they are contiguous, as they are in DAFIF.
 */
final class DafifReader {

  /**
   * Defines which files a class reads and how its records are grouped for display.
   */
  enum Kind {
    AIRPORT,
    RUNWAY,
    ILS,
    NAVAID,
    WAYPOINT,
    AIRWAY,
    PROCEDURE,
    BOUNDARY,
    SUAS,
    GENERIC
  }

  /**
   * A requested class: its display label, kind, primary record type and, for procedures, the DAFIF procedure codes it shows.
   */
  record Selection(String label, Kind kind, DafifRecordType type, String procedures) {
  }

  /**
   * One DAFIF line, split into its spec's named fields. Absent and blank fields read as empty strings.
   */
  record Row(DafifRecordType type, Map<String, String> fields) {

    String get(String field) {
      return fields.getOrDefault(field, "");
    }
  }

  /**
   * Rows grouped for display: a single row, an airport with its runways and procedure names by procedure code, the
   * segments of an airway, procedure or airspace in file order, or an airspace's parent row with its segments.
   * {@code airport} is the airport row a runway or ILS belongs to, when known.
   */
  record DafifRecord(Selection selection, Row head, List<Row> members, Map<String, Set<String>> procedures, Row airport) {
  }

  /**
   * Classes with tailored DAFIF views, in the order shown by {@code --list-records}.
   */
  static final List<String> PROFILES = List.of(
      "Airport",
      "Runway",
      "Ils",
      "Navaid",
      "Waypoint",
      "Airway",
      "Sid",
      "Star",
      "Approach",
      "Procedure",
      "Boundary",
      "Suas"
  );

  private static final Map<String, Selection> SELECTIONS = Map.ofEntries(
      entry("airport", new Selection("Airport", Kind.AIRPORT, DafifRecordType.ARPT, "")),
      entry("runway", new Selection("Runway", Kind.RUNWAY, DafifRecordType.RWY, "")),
      entry("ils", new Selection("Ils", Kind.ILS, DafifRecordType.ILS, "")),
      entry("localizer", new Selection("Ils", Kind.ILS, DafifRecordType.ILS, "")),
      entry("navaid", new Selection("Navaid", Kind.NAVAID, DafifRecordType.NAV, "")),
      entry("waypoint", new Selection("Waypoint", Kind.WAYPOINT, DafifRecordType.WPT, "")),
      entry("airway", new Selection("Airway", Kind.AIRWAY, DafifRecordType.ATS, "")),
      entry("star", new Selection("Star", Kind.PROCEDURE, DafifRecordType.TRM_SEG, "1")),
      entry("sid", new Selection("Sid", Kind.PROCEDURE, DafifRecordType.TRM_SEG, "2")),
      entry("approach", new Selection("Approach", Kind.PROCEDURE, DafifRecordType.TRM_SEG, "3")),
      entry("procedure", new Selection("Procedure", Kind.PROCEDURE, DafifRecordType.TRM_SEG, "123")),
      entry("boundary", new Selection("Boundary", Kind.BOUNDARY, DafifRecordType.BDRY_PAR, "")),
      entry("suas", new Selection("Suas", Kind.SUAS, DafifRecordType.SUAS_PAR, ""))
  );

  private DafifReader() {
  }

  /**
   * Resolves a class name: a tailored view such as {@code Airport}, or a DAFIF file name such as {@code TRM_PAR}.
   *
   * @throws ArincTextReader.UnknownClassException if the class is unavailable, with a message listing the choices
   */
  static Selection select(String requested) {
    Selection selection = SELECTIONS.get(requested.toLowerCase(Locale.ROOT));
    if (selection != null) {
      return selection;
    }
    return Arrays.stream(DafifRecordType.values())
        .filter(type -> type.name().equalsIgnoreCase(requested) || type.name().replace("_", "").equalsIgnoreCase(requested))
        .findFirst()
        .map(type -> new Selection(type.name(), Kind.GENERIC, type, ""))
        .orElseThrow(() -> new ArincTextReader.UnknownClassException(
            "DAFIF has no " + RecordSummary.clean(requested) + " records; choose from " + String.join(", ", classes()) + "."
        ));
  }

  /**
   * Returns the tailored views followed by the DAFIF file names that can be shown field by field.
   */
  static List<String> classes() {
    List<String> result = new ArrayList<>(PROFILES);
    Arrays.stream(DafifRecordType.values())
        .map(Enum::name)
        .filter(name -> !SELECTIONS.containsKey(name.toLowerCase(Locale.ROOT)))
        .forEach(result::add);
    return result;
  }

  /**
   * Calls the consumer for each selected group of records. Returning {@code false} from the consumer stops reading.
   *
   * @throws java.nio.file.NoSuchFileException if a file the class needs is missing from the folder or archive
   */
  static void read(DafifSource source, Selection selection, String identifier, Predicate<DafifRecord> consumer)
      throws IOException {
    requireNonNull(consumer, "consumer");
    switch (selection.kind()) {
      case AIRPORT -> readAirports(source, selection, identifier, consumer);
      case RUNWAY, ILS -> readAirportMembers(source, selection, identifier, consumer);
      case AIRWAY, PROCEDURE -> readGroups(source, selection, identifier, consumer);
      case BOUNDARY, SUAS -> readAirspaces(source, selection, identifier, consumer);
      case NAVAID, WAYPOINT, GENERIC -> readSingle(source, selection, identifier, consumer);
    }
  }

  private static void readSingle(DafifSource source, Selection selection, String identifier,
      Predicate<DafifRecord> consumer) throws IOException {
    try (Rows rows = open(source, selection.type())) {
      Row row;
      while ((row = rows.next()) != null) {
        if (matches(identifiers(selection, row, null), identifier)
            && !consumer.test(new DafifRecord(selection, row, List.of(), Map.of(), null))) {
          return;
        }
      }
    }
  }

  /**
   * Shows airports with their runway identifiers and procedure names. Runways and procedures are read only for the
   * airports that match.
   */
  private static void readAirports(DafifSource source, Selection selection, String identifier,
      Predicate<DafifRecord> consumer) throws IOException {
    Map<String, Row> airports = new LinkedHashMap<>();
    try (Rows rows = open(source, DafifRecordType.ARPT)) {
      Row row;
      while ((row = rows.next()) != null) {
        if (matches(identifiers(selection, row, null), identifier)) {
          airports.putIfAbsent(row.get("airportIdentification"), row);
        }
      }
    }
    if (airports.isEmpty()) {
      return;
    }

    Map<String, List<Row>> runways = new HashMap<>();
    try (Rows rows = open(source, DafifRecordType.RWY)) {
      Row row;
      while ((row = rows.next()) != null) {
        if (airports.containsKey(row.get("airportIdentification"))) {
          runways.computeIfAbsent(row.get("airportIdentification"), k -> new ArrayList<>()).add(row);
        }
      }
    }

    Map<String, Map<String, Set<String>>> procedures = new HashMap<>();
    try (Rows rows = open(source, DafifRecordType.TRM_PAR)) {
      Row row;
      while ((row = rows.next()) != null) {
        if (airports.containsKey(row.get("airportIdentification"))) {
          procedures.computeIfAbsent(row.get("airportIdentification"), k -> new TreeMap<>())
              .computeIfAbsent(row.get("terminalProcedureType"), k -> new TreeSet<>())
              .add(procedureCode(row.get("terminalIdentifier")));
        }
      }
    }

    for (Row airport : airports.values()) {
      String key = airport.get("airportIdentification");
      if (!consumer.test(new DafifRecord(selection, airport, runways.getOrDefault(key, List.of()),
          procedures.getOrDefault(key, Map.of()), null))) {
        return;
      }
    }
  }

  /**
   * Shows runways or ILS components, which name their airport only by its DAFIF identifier, so airports are read first to
   * match ICAO and FAA/host identifiers.
   */
  private static void readAirportMembers(DafifSource source, Selection selection, String identifier,
      Predicate<DafifRecord> consumer) throws IOException {
    Map<String, Row> airports = new HashMap<>();
    try (Rows rows = open(source, DafifRecordType.ARPT)) {
      Row row;
      while ((row = rows.next()) != null) {
        airports.putIfAbsent(row.get("airportIdentification"), row);
      }
    }

    try (Rows rows = open(source, selection.type())) {
      Row row;
      while ((row = rows.next()) != null) {
        Row airport = airports.get(row.get("airportIdentification"));
        if (matches(identifiers(selection, row, airport), identifier)
            && !consumer.test(new DafifRecord(selection, row, List.of(), Map.of(), airport))) {
          return;
        }
      }
    }
  }

  private static void readGroups(DafifSource source, Selection selection, String identifier,
      Predicate<DafifRecord> consumer) throws IOException {
    try (Rows rows = open(source, selection.type())) {
      List<Row> group = new ArrayList<>();
      String groupKey = null;
      Row row;
      while ((row = rows.next()) != null) {
        if (selection.kind() == Kind.PROCEDURE && !selection.procedures().contains(row.get("terminalProcedureType"))) {
          continue;
        }
        String key = groupKey(selection, row);
        if (!key.equals(groupKey)) {
          if (!emit(selection, null, group, identifier, consumer)) {
            return;
          }
          group = new ArrayList<>();
          groupKey = key;
        }
        group.add(row);
      }
      emit(selection, null, group, identifier, consumer);
    }
  }

  /**
   * Shows boundaries or special use airspaces: each parent record with its segments. Parents are matched first, then the
   * much larger segment file is read for those parents only.
   */
  private static void readAirspaces(DafifSource source, Selection selection, String identifier,
      Predicate<DafifRecord> consumer) throws IOException {
    DafifRecordType segmentType = selection.kind() == Kind.BOUNDARY ? DafifRecordType.BDRY : DafifRecordType.SUAS;
    Map<String, Row> parents = new LinkedHashMap<>();
    try (Rows rows = open(source, selection.type())) {
      Row row;
      while ((row = rows.next()) != null) {
        if (matches(identifiers(selection, row, null), identifier)) {
          parents.putIfAbsent(groupKey(selection, row), row);
        }
      }
    }
    if (parents.isEmpty()) {
      return;
    }

    // DAFIF sorts segments by their parent's identifier, so each parent is shown when its run of segments ends rather
    // than after the whole segment file is read. Parents without segments are shown last.
    Map<String, List<Row>> segments = new LinkedHashMap<>();
    try (Rows rows = open(source, segmentType)) {
      String current = null;
      Row row;
      while ((row = rows.next()) != null) {
        String key = groupKey(selection, row);
        if (!key.equals(current)) {
          if (current != null && !emitAirspace(selection, parents, segments, current, consumer)) {
            return;
          }
          current = key;
        }
        if (parents.containsKey(key)) {
          segments.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }
      }
      if (current != null && !emitAirspace(selection, parents, segments, current, consumer)) {
        return;
      }
    }

    for (Map.Entry<String, Row> parent : parents.entrySet()) {
      if (!consumer.test(new DafifRecord(selection, parent.getValue(), segments.getOrDefault(parent.getKey(), List.of()),
          Map.of(), null))) {
        return;
      }
    }
  }

  /**
   * Shows a parent with its segments and forgets both, if the parent was selected.
   */
  private static boolean emitAirspace(Selection selection, Map<String, Row> parents, Map<String, List<Row>> segments,
      String key, Predicate<DafifRecord> consumer) {
    Row parent = parents.remove(key);
    if (parent == null) {
      return true;
    }
    return consumer.test(new DafifRecord(selection, parent, List.copyOf(segments.remove(key)), Map.of(), null));
  }

  private static boolean emit(Selection selection, Row airport, List<Row> group, String identifier,
      Predicate<DafifRecord> consumer) {
    if (group.isEmpty() || !matches(identifiers(selection, group.get(0), airport), identifier)) {
      return true;
    }
    return consumer.test(new DafifRecord(selection, group.get(0), List.copyOf(group), Map.of(), airport));
  }

  private static String groupKey(Selection selection, Row row) {
    return switch (selection.kind()) {
      case AIRWAY -> row.get("atsIdentifier");
      case PROCEDURE -> row.get("airportIdentification") + "|" + row.get("terminalProcedureType") + "|"
          + row.get("terminalIdentifier");
      case BOUNDARY -> row.get("boundaryIdentification");
      case SUAS -> row.get("suasIdentification") + "|" + row.get("sector");
      default -> "";
    };
  }

  private static boolean matches(List<String> identifiers, String identifier) {
    return identifier == null || identifiers.stream().anyMatch(identifier::equalsIgnoreCase);
  }

  /**
   * Returns the values matched by {@code -i}. Airports match by ICAO code, DAFIF identifier or FAA/host identifier, and
   * records at an airport also match as {@code AIRPORT/IDENTIFIER}. Generic views use the first value as their heading.
   */
  static List<String> identifiers(Selection selection, Row row, Row airport) {
    List<String> values = new ArrayList<>();
    switch (selection.kind()) {
      case AIRPORT -> add(values, row.get("icaoCode"), row.get("airportIdentification"),
          row.get("faaHostCountryIdentifier"));
      case RUNWAY -> {
        List<String> airports = airportKeys(row, airport);
        values.addAll(airports);
        qualify(values, airports, row.get("lowEndIdentifier"), row.get("highEndIdentifier"));
        for (String end : List.of(row.get("lowEndIdentifier"), row.get("highEndIdentifier"))) {
          qualify(values, airports, end.isEmpty() ? "" : "RW" + end);
        }
      }
      case ILS -> {
        List<String> airports = airportKeys(row, airport);
        String runway = row.get("runwayIdentifier");
        add(values, row.get("ilsNavaidIdentifier"));
        values.addAll(airports);
        qualify(values, airports, runway, runway.isEmpty() ? "" : "RW" + runway, row.get("ilsNavaidIdentifier"));
      }
      case NAVAID -> add(values, row.get("navaidIdentifier"));
      case WAYPOINT -> {
        add(values, row.get("waypointIdentifierWptIdent"), row.get("icaoCode"));
        qualify(values, List.of(row.get("icaoCode")), row.get("waypointIdentifierWptIdent"));
      }
      case AIRWAY -> add(values, row.get("atsIdentifier"));
      case PROCEDURE -> {
        List<String> airports = new ArrayList<>();
        add(airports, row.get("icaoCode"), row.get("airportIdentification"));
        String code = procedureCode(row.get("terminalIdentifier"));
        add(values, code);
        values.addAll(airports);
        qualify(values, airports, code);
      }
      case BOUNDARY -> add(values, row.get("boundaryIdentification"), row.get("name"));
      case SUAS -> add(values, row.get("suasIdentification"), row.get("name"));
      case GENERIC -> {
        List<String> fields = fieldNames(row.type());
        add(values, row.get(fields.get(0)), row.get("icaoCode"));
      }
    }
    return values.stream().distinct().toList();
  }

  private static List<String> airportKeys(Row row, Row airport) {
    List<String> keys = new ArrayList<>();
    if (airport != null) {
      add(keys, airport.get("icaoCode"));
    }
    add(keys, row.get("airportIdentification"));
    if (airport != null) {
      add(keys, airport.get("faaHostCountryIdentifier"));
    }
    return keys;
  }

  private static void add(List<String> values, String... candidates) {
    Arrays.stream(candidates).filter(value -> !value.isEmpty()).forEach(values::add);
  }

  private static void qualify(List<String> values, List<String> airports, String... identifiers) {
    for (String airport : airports) {
      for (String identifier : identifiers) {
        if (!airport.isEmpty() && !identifier.isEmpty()) {
          values.add(airport + "/" + identifier);
        }
      }
    }
  }

  /**
   * Returns the code at the start of a DAFIF terminal identifier, e.g. {@code I04R} from {@code I04R   ILS RW04R}.
   */
  static String procedureCode(String terminalIdentifier) {
    String stripped = terminalIdentifier.strip();
    int space = stripped.indexOf(' ');
    return space < 0 ? stripped : stripped.substring(0, space);
  }

  /**
   * Returns the name after the code in a DAFIF terminal identifier, e.g. {@code ILS RW04R}, or an empty string.
   */
  static String procedureName(String terminalIdentifier) {
    String stripped = terminalIdentifier.strip();
    int space = stripped.indexOf(' ');
    return space < 0 ? "" : stripped.substring(space).strip();
  }

  static List<String> fieldNames(DafifRecordType type) {
    return spec(type).recordFields().stream().map(DafifRecordField::fieldName).toList();
  }

  private static DafifRecordSpec spec(DafifRecordType type) {
    return DafifVersion.V81.specs().stream()
        .filter(spec -> spec.recordType() == type)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("boogie-dafif has no spec for " + type));
  }

  private static Rows open(DafifSource source, DafifRecordType type) throws IOException {
    return new Rows(source.open(type), type, fieldNames(type));
  }

  /**
   * Iterates the rows of one DAFIF file, skipping its header line.
   */
  private static final class Rows implements AutoCloseable {

    private final BufferedReader reader;
    private final DafifRecordType type;
    private final List<String> fields;
    private boolean started;

    Rows(BufferedReader reader, DafifRecordType type, List<String> fields) {
      this.reader = reader;
      this.type = type;
      this.fields = fields;
    }

    Row next() throws IOException {
      if (!started) {
        started = true;
        reader.readLine();
      }
      String line;
      do {
        line = reader.readLine();
      } while (line != null && line.isBlank());
      if (line == null) {
        return null;
      }

      String[] values = line.split("\t", -1);
      Map<String, String> named = new HashMap<>();
      for (int i = 0; i < fields.size() && i < values.length; i++) {
        String value = values[i].strip();
        if (!value.isEmpty()) {
          named.put(fields.get(i), value);
        }
      }
      return new Row(type, named);
    }

    @Override
    public void close() throws IOException {
      reader.close();
    }
  }
}
