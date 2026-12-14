package org.mitre.boogie.cli;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Properties;
import java.util.zip.GZIPInputStream;
import javax.xml.stream.XMLStreamException;

import org.mitre.tdp.boogie.arinc.ArincVersion;

/**
 * Command-line entry point for compact views of ARINC 424 records in XML or fixed-width text.
 */
public final class BoogieCli {

  /**
   * Supplement used for fixed-width text when {@code -s} is omitted. V22 also reads most older files, as its fields are a superset.
   */
  static final ArincVersion DEFAULT_VERSION = ArincVersion.V22;

  private static final String HELP = """
      Usage: boogie -f FILE -c CLASS [-i IDENTIFIER] [-s SUPPLEMENT] [-n COUNT]

      Print compact views of ARINC 424 records from XML or legacy fixed-width text, or of DAFIF 8.1
      records from a DAFIF zip or extracted folder. The format is detected from the content;
      gzip-compressed input is accepted.

        -f, --file FILE              Input file, DAFIF zip or folder, or - for standard input
        -c, --class CLASS            Record class, e.g. Airport, Runway, Approach (case-insensitive)
        -i, --id IDENTIFIER          Exact identifier match (case-insensitive)
        -s, --supplement SUPPLEMENT  ARINC 424 supplement for text files, e.g. 19 or V22_NAV (default V22;
                                     use 19 for FAA CIFP)
        -n, --limit COUNT            Stop after COUNT matches
            --list-records          List record classes for XML, the text supplement and DAFIF
        -h, --help                  Show this help
        -v, --version               Show the boogie version and the Boogie version it uses

      Examples:
        boogie -f file.xml -c Airport -i KBOS
        boogie -f cifp.dat -s 19 -c Approach -i KBOS
        boogie -f LidoMIT.dat.gz -c Airway -i J75
        boogie -f DAFIF8_1_2601.zip -c Approach -i KBOS/I04R
        cat file.xml | boogie -f - -c Waypoint -n 5

      -i also matches a record's airport or AIRPORT/IDENTIFIER, so -c Runway -i KBOS lists KBOS
      runways and -c Approach -i KBOS/I04R selects one approach.
      Missing values display as -. Diagnostics go to stderr.
      Exit codes: 0 success, 1 input/output error, 2 usage error.
      """;

  private BoogieCli() {
  }

  /**
   * Runs the command and exits with its status.
   *
   * <p>Output is written in UTF-8 whatever the locale: views use symbols such as {@code —}, {@code °} and {@code →},
   * which {@code System.out} would write as {@code ?} where the locale is not UTF-8, e.g. {@code LANG=C}.
   *
   * @param args command-line arguments; see {@code boogie --help}
   */
  public static void main(String[] args) {
    PrintStream stdout = new PrintStream(
        new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 1 << 16), false, StandardCharsets.UTF_8);
    PrintStream stderr = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
    int status = run(args, System.in, stdout, stderr);
    stdout.flush();
    System.exit(status);
  }

  /**
   * Executes the command without closing caller-owned standard streams.
   *
   * @param args   command-line arguments; see {@code boogie --help}
   * @param stdin  input read when the file is {@code -}
   * @param stdout destination for record output
   * @param stderr destination for diagnostics
   * @return 0 for success, 1 for input/output errors, 2 for usage errors
   */
  public static int run(String[] args, InputStream stdin, PrintStream stdout, PrintStream stderr) {
    Options options;
    try {
      options = Options.parse(args);
    } catch (IllegalArgumentException e) {
      stderr.println("boogie: " + e.getMessage());
      stderr.println("Try 'boogie --help' for usage.");
      return 2;
    }

    if (options.help) {
      stdout.print(HELP);
      return stdout.checkError() ? 1 : 0;
    }
    if (options.showVersion) {
      stdout.println(version());
      return stdout.checkError() ? 1 : 0;
    }
    if (options.listRecords) {
      stdout.println("XML: " + String.join(", ", RecordSummary.PROFILES) + " (other element names: generic view)");
      stdout.println("Text (" + options.version + "): " + String.join(", ", ArincTextReader.classes(options.version)));
      stdout.println("DAFIF: " + String.join(", ", DafifReader.classes()));
      return stdout.checkError() ? 1 : 0;
    }

    try {
      if (options.file.equals("-")) {
        return view(stdin, null, options, stdout, stderr);
      }
      Path path = Path.of(options.file);
      if (Files.isDirectory(path) || (Files.isRegularFile(path) && DafifSource.isZip(path))) {
        return viewDafif(path, options, stdout, stderr);
      }
      try (InputStream input = Files.newInputStream(path)) {
        return view(input, () -> decompress(new BufferedInputStream(Files.newInputStream(path))), options, stdout,
            stderr);
      }
    } catch (ArincTextReader.UnknownClassException e) {
      stderr.println("boogie: " + e.getMessage());
      return 2;
    } catch (IOException | XMLStreamException | InvalidPathException e) {
      stderr.println("boogie: " + RecordSummary.clean(e.getMessage()));
      return 1;
    }
  }

  /**
   * Shows ARINC 424 XML or text records.
   *
   * @param reopen opens the input again, so procedure and airway views can index fixes in a first pass; {@code null}
   *               for standard input, which is read once
   */
  private static int view(InputStream source, ArincTextReader.Opener reopen, Options options, PrintStream stdout,
      PrintStream stderr)
      throws IOException, XMLStreamException {
    InputStream input = decompress(new BufferedInputStream(source));
    boolean xml = isXml(input);
    ArincTextReader.Selection selection = xml ? null : ArincTextReader.select(options.version, options.record);
    long[] matches = {0};
    int malformed = 0;

    if (xml && RecordSummary.needsReferences(options.record) && reopen != null) {
      // Legs refer to fixes defined anywhere in the document, often after them, and controlled airspaces to their
      // centers, so these are indexed in a first pass.
      XmlReferences references = XmlReferences.create();
      try (InputStream first = reopen.open()) {
        XmlRecordReader.read(first, Set.of(), references, (record, port) -> true);
      }
      XmlRecordReader.read(input, RecordSummary.elementNames(options.record), (record, port) -> {
        if (!RecordSummary.matches(record, port, options.identifier, references)) {
          return true;
        }
        return print(RecordSummary.format(record, port, references), matches, options, stdout);
      });
    } else if (xml && RecordSummary.needsReferences(options.record)) {
      // Standard input is read once, so matching procedures, airways and airspaces are held until the end of the
      // document, by when every fix has been seen. A controlled airspace is matched by its center's identifier, which
      // may also follow it, so each is held and matched at the end.
      XmlReferences references = XmlReferences.create();
      List<Map.Entry<XmlElement, String>> held = new ArrayList<>();
      XmlRecordReader.read(input, RecordSummary.elementNames(options.record), references, (record, port) -> {
        if (RecordSummary.matchesByReference(record)
            || (held.size() < options.limit && RecordSummary.matches(record, port, options.identifier))) {
          held.add(Map.entry(record, port));
        }
        return true;
      });
      for (Map.Entry<XmlElement, String> record : held) {
        if (!RecordSummary.matches(record.getKey(), record.getValue(), options.identifier, references)) {
          continue;
        }
        if (!print(RecordSummary.format(record.getKey(), record.getValue(), references), matches, options, stdout)) {
          break;
        }
      }
    } else if (xml) {
      XmlRecordReader.read(input, RecordSummary.elementNames(options.record), (record, port) -> {
        if (!RecordSummary.matches(record, port, options.identifier)) {
          return true;
        }
        return print(RecordSummary.format(record, port), matches, options, stdout);
      });
    } else {
      malformed = ArincTextReader.read(
          input,
          reopen,
          options.version,
          selection,
          options.identifier,
          record -> print(ArincTextSummary.format(record), matches, options, stdout)
      );
    }

    if (stdout.checkError()) {
      stderr.println("boogie: could not write output.");
      return 1;
    }
    if (malformed > 0) {
      stderr.println("boogie: skipped " + malformed + " " + selection.label()
          + " line(s) that were not " + selection.spec().recordLength() + " characters long.");
    }
    if (matches[0] == 0) {
      stderr.println("boogie: no matching " + RecordSummary.clean(options.record) + " records"
          + (options.identifier == null ? "" : " for identifier " + RecordSummary.clean(options.identifier))
          + (xml ? "." : " in ARINC " + options.version + " text."));
    }
    return 0;
  }

  /**
   * Returns {@code boogie VERSION (Boogie VERSION)}, read from the {@code version.properties} resource the build
   * generates.
   */
  static String version() {
    Properties properties = new Properties();
    try (InputStream input = BoogieCli.class.getResourceAsStream("version.properties")) {
      if (input != null) {
        properties.load(input);
      }
    } catch (IOException e) {
      // Report the version as unknown rather than failing.
    }
    return "boogie " + properties.getProperty("version", "unknown")
        + " (Boogie " + properties.getProperty("boogieVersion", "unknown") + ")";
  }

  /**
   * Shows DAFIF records from a folder or zip archive. ZIP archives are read only as DAFIF releases.
   */
  private static int viewDafif(Path path, Options options, PrintStream stdout, PrintStream stderr)
      throws IOException {
    DafifReader.Selection selection = DafifReader.select(options.record);
    boolean folder = Files.isDirectory(path);
    long[] matches = {0};
    try (DafifSource source = folder ? DafifSource.folder(path) : DafifSource.zip(path)) {
      if (!source.isDafif()) {
        stderr.println("boogie: " + RecordSummary.clean(path.toString()) + (folder
            ? " is a folder but holds no DAFIF files (expected DAFIFT/ARPT/ARPT.TXT or similar)."
            : " is a ZIP archive but holds no DAFIF files; ZIP archives are read only as DAFIF releases."));
        return 1;
      }
      DafifReader.read(source, selection, options.identifier,
          record -> print(DafifSummary.format(record), matches, options, stdout));
    }

    if (stdout.checkError()) {
      stderr.println("boogie: could not write output.");
      return 1;
    }
    if (matches[0] == 0) {
      stderr.println("boogie: no matching " + selection.label() + " records"
          + (options.identifier == null ? "" : " for identifier " + RecordSummary.clean(options.identifier))
          + " in DAFIF.");
    }
    return 0;
  }

  private static boolean print(String text, long[] matches, Options options, PrintStream stdout) {
    if (matches[0] > 0) {
      stdout.println();
    }
    stdout.println(text);
    matches[0]++;
    return !stdout.checkError() && matches[0] < options.limit;
  }

  /**
   * Unwraps gzip input while preserving support for {@link InputStream#mark(int)} and {@link InputStream#reset()} during
   * format detection.
   */
  static InputStream decompress(BufferedInputStream input) throws IOException {
    input.mark(4);
    byte[] magic = input.readNBytes(4);
    input.reset();

    if (magic.length >= 2 && (magic[0] & 0xff) == 0x1f && (magic[1] & 0xff) == 0x8b) {
      return new BufferedInputStream(new GZIPInputStream(input, 1 << 16), 1 << 16);
    }
    if (magic.length == 4 && Arrays.equals(magic, new byte[] {'P', 'K', 3, 4})) {
      throw new IOException("ZIP archives are read only as DAFIF releases given with -f FILE, not from standard input.");
    }
    return input;
  }

  /**
   * Returns whether the first character after an optional byte-order mark and whitespace is {@code <}.
   */
  private static boolean isXml(InputStream input) throws IOException {
    int limit = 8192;
    input.mark(limit);
    try {
      for (int i = 0; i < limit; i++) {
        int next = input.read();
        if (next < 0) {
          return false;
        }
        if (next == 0xEF || next == 0xBB || next == 0xBF || Character.isWhitespace(next)) {
          continue;
        }
        return next == '<';
      }
      return false;
    } finally {
      input.reset();
    }
  }

  private record Options(String file, String record, String identifier, long limit, ArincVersion version, boolean help,
      boolean showVersion, boolean listRecords) {

    static Options parse(String[] args) {
      String file = null;
      String record = null;
      String identifier = null;
      long limit = Long.MAX_VALUE;
      ArincVersion version = DEFAULT_VERSION;
      boolean help = false;
      boolean showVersion = false;
      boolean listRecords = false;

      for (int i = 0; i < args.length; i++) {
        String option = args[i];
        if (option.equals("-h") || option.equals("--help")) {
          help = true;
          continue;
        }
        if (option.equals("-v") || option.equals("--version")) {
          showVersion = true;
          continue;
        }
        if (option.equals("--list-records")) {
          listRecords = true;
          continue;
        }
        if (!option.equals("-f") && !option.equals("--file")
            && !option.equals("-c") && !option.equals("--class")
            && !option.equals("-r") && !option.equals("--record")
            && !option.equals("-s") && !option.equals("--supplement")
            && !option.equals("-i") && !option.equals("--id")
            && !option.equals("-n") && !option.equals("--limit")) {
          throw new IllegalArgumentException("unknown option: " + RecordSummary.clean(option));
        }
        if (++i == args.length || (args[i].startsWith("-") && !args[i].equals("-"))) {
          throw new IllegalArgumentException("missing value for " + option);
        }
        String value = args[i];
        if (value.isBlank()) {
          throw new IllegalArgumentException("empty value for " + option);
        }

        switch (option) {
          case "-f", "--file" -> file = value;
          case "-c", "--class", "-r", "--record" -> record = value;
          case "-s", "--supplement" -> version = parseVersion(value);
          case "-i", "--id" -> identifier = value;
          case "-n", "--limit" -> {
            try {
              limit = Long.parseLong(value);
              if (limit < 1) {
                throw new NumberFormatException();
              }
            } catch (NumberFormatException e) {
              throw new IllegalArgumentException("--limit must be a positive integer.");
            }
          }
          default -> throw new AssertionError(option);
        }
      }

      if (!help && !showVersion && !listRecords && (file == null || record == null)) {
        throw new IllegalArgumentException("--file and --class are required.");
      }
      return new Options(file, record, identifier, limit, version, help, showVersion, listRecords);
    }

    /**
     * Accepts enum names without regard to case, with or without the leading {@code V}, e.g. {@code V18}, {@code v22_nav}
     * or {@code 21}.
     */
    private static ArincVersion parseVersion(String value) {
      String name = value.strip().toUpperCase(Locale.ROOT);
      return ArincVersion.parse(name.startsWith("V") ? name : "V" + name)
          .orElseThrow(() -> new IllegalArgumentException(
              "unknown ARINC 424 supplement: " + RecordSummary.clean(value) + "; choose from "
                  + String.join(", ", Arrays.stream(ArincVersion.values()).map(Enum::name).toList()) + "."
          ));
    }
  }
}
