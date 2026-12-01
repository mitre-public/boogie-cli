package org.mitre.boogie.cli;

import static java.util.Map.entry;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.mitre.tdp.boogie.dafif.DafifRecordType;

/**
 * Locates DAFIF files in an extracted folder or a zip archive.
 * <p>
 * A DAFIF 8.1 release keeps its current data in {@code DAFIFT/<GROUP>/<FILE>.TXT}, usually below a {@code DAFIF8_1} folder,
 * alongside files with the same names in {@code T_TRANS} (changes since the last cycle) and in heliport groups such as
 * {@code TRMH} and {@code SUPPH}. Each file is found below a {@code DAFIFT} folder at any depth; without one, at
 * {@code <GROUP>/<FILE>.TXT} or as {@code <FILE>.TXT} anywhere outside those other folders. Names match without regard to
 * case.
 */
final class DafifSource implements Closeable {

  /**
   * Where each record type lives below the {@code DAFIFT} folder.
   */
  static final Map<DafifRecordType, String> FILES = Map.ofEntries(
      entry(DafifRecordType.ARPT, "ARPT/ARPT.TXT"),
      entry(DafifRecordType.RWY, "ARPT/RWY.TXT"),
      entry(DafifRecordType.ILS, "ARPT/ILS.TXT"),
      entry(DafifRecordType.NAV, "NAV/NAV.TXT"),
      entry(DafifRecordType.WPT, "WPT/WPT.TXT"),
      entry(DafifRecordType.ATS, "ATS/ATS.TXT"),
      entry(DafifRecordType.TRM_PAR, "TRM/TRM_PAR.TXT"),
      entry(DafifRecordType.TRM_SEG, "TRM/TRM_SEG.TXT"),
      entry(DafifRecordType.ADD_RWY, "SUPP/ADD_RWY.TXT"),
      entry(DafifRecordType.BDRY, "BDRY/BDRY.TXT"),
      entry(DafifRecordType.BDRY_PAR, "BDRY/BDRY_PAR.TXT"),
      entry(DafifRecordType.SUAS, "SUAS/SUAS.TXT"),
      entry(DafifRecordType.SUAS_PAR, "SUAS/SUAS_PAR.TXT")
  );

  /**
   * Folders whose files share names with current DAFIF files but hold other data.
   */
  private static final Set<String> OTHER_FOLDERS = Set.of("T_TRANS", "TRMH", "SUPPH", "HLPT");

  /**
   * Deep enough for {@code <folder>/DAFIF8_1/DAFIFT/<GROUP>/<FILE>.TXT} below the folder passed with {@code -f}.
   */
  private static final int MAX_DEPTH = 6;

  private final String name;
  private final Map<DafifRecordType, String> locations;
  private final Opener opener;
  private final Closeable resource;

  private DafifSource(String name, List<String> paths, Opener opener, Closeable resource) {
    this.name = name;
    this.locations = locate(paths);
    this.opener = opener;
    this.resource = resource;
  }

  /**
   * Opens an extracted DAFIF folder.
   */
  static DafifSource folder(Path folder) throws IOException {
    List<String> paths;
    try (Stream<Path> files = Files.walk(folder, MAX_DEPTH, FileVisitOption.FOLLOW_LINKS)) {
      paths = files
          .filter(Files::isRegularFile)
          .map(file -> folder.relativize(file).toString().replace('\\', '/'))
          .filter(DafifSource::isText)
          .toList();
    }
    return new DafifSource(folder.toString(), paths, path -> Files.newInputStream(folder.resolve(path)), () -> {
    });
  }

  /**
   * Opens a DAFIF zip archive, such as a {@code DAFIF8_1_2601.zip} release, without extracting it.
   */
  static DafifSource zip(Path archive) throws IOException {
    ZipFile zip = new ZipFile(archive.toFile());
    try {
      List<String> paths = zip.stream()
          .filter(entry -> !entry.isDirectory())
          .map(ZipEntry::getName)
          .filter(DafifSource::isText)
          .toList();
      return new DafifSource(archive.toString(), paths, path -> zip.getInputStream(zip.getEntry(path)), zip);
    } catch (RuntimeException e) {
      zip.close();
      throw e;
    }
  }

  /**
   * Returns whether a file starts with the zip local file header signature.
   */
  static boolean isZip(Path file) throws IOException {
    try (InputStream input = Files.newInputStream(file)) {
      return Arrays.equals(input.readNBytes(4), new byte[] {'P', 'K', 3, 4});
    }
  }

  /**
   * Returns whether any DAFIF file was found.
   */
  boolean isDafif() {
    return !locations.isEmpty();
  }

  /**
   * Opens the file holding a record type.
   *
   * @throws NoSuchFileException if the folder or archive has no such file
   */
  BufferedReader open(DafifRecordType type) throws IOException {
    String path = locations.get(type);
    if (path == null) {
      throw new NoSuchFileException(name, null, "no DAFIFT/" + FILES.get(type) + " found");
    }
    return new BufferedReader(new InputStreamReader(opener.open(path), StandardCharsets.ISO_8859_1), 1 << 16);
  }

  /**
   * Returns the location of each record type's file within the folder or archive, for diagnostics and tests.
   */
  Map<DafifRecordType, String> locations() {
    return locations;
  }

  @Override
  public void close() throws IOException {
    resource.close();
  }

  private static Map<DafifRecordType, String> locate(List<String> paths) {
    Map<DafifRecordType, String> result = new EnumMap<>(DafifRecordType.class);
    for (Map.Entry<DafifRecordType, String> file : FILES.entrySet()) {
      String expected = file.getValue().toUpperCase(Locale.ROOT);
      String fileName = expected.substring(expected.indexOf('/') + 1);
      Optional<String> found = shortest(paths, path -> upper(path).endsWith("DAFIFT/" + expected))
          .or(() -> shortest(paths, path -> !inOtherFolder(path)
              && (upper(path).equals(expected) || upper(path).endsWith("/" + expected))))
          .or(() -> shortest(paths, path -> !inOtherFolder(path)
              && (upper(path).equals(fileName) || upper(path).endsWith("/" + fileName))));
      found.ifPresent(path -> result.put(file.getKey(), path));
    }
    return result;
  }

  private static Optional<String> shortest(List<String> paths, Predicate<String> filter) {
    return paths.stream()
        .filter(filter)
        .min(Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder()));
  }

  private static boolean inOtherFolder(String path) {
    String[] parts = upper(path).split("/");
    return Arrays.stream(parts, 0, parts.length - 1).anyMatch(OTHER_FOLDERS::contains);
  }

  private static boolean isText(String path) {
    return upper(path).endsWith(".TXT");
  }

  private static String upper(String path) {
    return path.toUpperCase(Locale.ROOT);
  }

  @FunctionalInterface
  private interface Opener {
    InputStream open(String path) throws IOException;
  }
}
