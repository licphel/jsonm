package io.viki.jsonm;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Indexes line directives once per compilation. No source text is retained by the resulting nodes.
 */
final class ConditionalLines {
  private static final Pattern START = Pattern.compile("(?m)^\\h*@(if|elif|else|endif)(?![\\w:/.-])");
  private static final Pattern END = Pattern.compile("\\h*(?://.*)?");
  private static final Pattern COMMENTS = Pattern.compile(
      "\"(?:[^\"\\\\\\r\\n]|\\\\.)*+\"|'(?:[^'\\\\\\r\\n]|\\\\.)*+'|//[^\\r\\n]*|/\\*(?s:.*?)\\*/");

  private ConditionalLines() {
  }

  /**
   * Validates line directives and indexes their branch relationships for the parser.
   *
   * @param text the complete source document
   * @return directives keyed by their source offsets, or an empty map when none are present
   * @throws IllegalArgumentException if directives are malformed or unbalanced
   */
  static Map<Integer, Directive> compile(String text) {
    var start = START.matcher(text);
    if (!start.find()) {
      return Map.of();
    }
    var comments = COMMENTS.matcher(text);
    boolean hasComment = comments.find();
    var directives = new HashMap<Integer, Directive>();
    var nesting = new ArrayDeque<Directive>();
    int line = 1;
    int cursor = 0;
    do {
      while (hasComment && comments.end() <= start.start()) {
        hasComment = comments.find();
      }
      if (hasComment && comments.start() <= start.start()) {
        continue;
      }
      while (cursor < start.start()) {
        if (text.charAt(cursor++) == '\n') {
          line++;
        }
      }
      int end = text.indexOf('\n', start.end());
      if (end < 0) {
        end = text.length();
      }
      String kind = start.group(1);
      String tail = text.substring(start.end(), end).stripTrailing();
      EnvExpression condition = env -> true;
      if (kind.equals("if") || kind.equals("elif")) {
        try {
          condition = new Parser(tail).condition();
        } catch (IllegalArgumentException cause) {
          throw error(line, "Invalid @" + kind + " expression: " + cause.getMessage());
        }
      } else if (!END.matcher(tail).matches()) {
        throw error(line, "Unexpected text after @" + kind);
      }
      var directive = new Directive(text.indexOf('@', start.start()), end, line, kind, condition, -1);
      if (!kind.equals("if")) {
        if (nesting.isEmpty()) {
          throw error(line, "Unexpected @" + kind);
        }
        var previous = nesting.pop();
        if (previous.kind.equals("else") && !kind.equals("endif")) {
          throw error(line, "Unexpected @" + kind + " after @else");
        }
        directives.put(previous.start, new Directive(previous.start, previous.end, previous.line,
            previous.kind, previous.condition, directive.start));
      }
      if (!kind.equals("endif")) {
        nesting.push(directive);
      } else {
        directives.put(directive.start, directive);
      }
    } while (start.find());
    if (!nesting.isEmpty()) {
      throw error(nesting.peek().line, "Missing @endif");
    }
    return directives;
  }

  private static IllegalArgumentException error(int line, String message) {
    return new IllegalArgumentException(message + " at " + line + ":1");
  }

  record Directive(int start, int end, int line, String kind, EnvExpression condition, int next) {
  }
}
