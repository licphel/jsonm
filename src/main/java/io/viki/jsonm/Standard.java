package io.viki.jsonm;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** The class loader safely publishes a single parsed standard library. */
final class Standard {
  static final String ID = "jsonm:std";
  private Standard() {
  }  static final Jsonm.Source SOURCE = read();

  private static Jsonm.Source read() {
    try (var stream = Standard.class.getResourceAsStream("std.jsonm")) {
      if (stream == null) {
        throw new IllegalStateException("Missing io/viki/jsonm/std.jsonm");
      }
      return new Parser(new String(stream.readAllBytes(), StandardCharsets.UTF_8), false, true).parse();
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }


}
