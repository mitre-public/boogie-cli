package org.mitre.boogie.cli;

import java.util.HashMap;
import java.util.Map;

/**
 * Records that procedures, airways and airspaces refer to by reference ID, gathered while reading an ARINC 424 XML
 * document.
 *
 * @param locations   the coordinates of every element with a {@code location}, such as the fixes legs refer to with
 *                    {@code fixRef}
 * @param taas        terminal arrival areas, which approach transitions refer to with {@code taaRef}
 * @param identifiers the {@code identifier} of every element that has one, such as the airport a controlled airspace
 *                    refers to with {@code controlledAirspaceCenterRef}
 */
record XmlReferences(Map<String, String> locations, Map<String, XmlElement> taas, Map<String, String> identifiers) {

  static final XmlReferences NONE = new XmlReferences(Map.of(), Map.of(), Map.of());

  /**
   * Returns empty references for a reader to fill.
   */
  static XmlReferences create() {
    return new XmlReferences(new HashMap<>(), new HashMap<>(), new HashMap<>());
  }
}
