package io.viki.jsonm;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReadmeTest {
  @TestFactory List<DynamicTest> examples() throws IOException {
    String readme = Files.readString(Path.of("README.md"));
    String pattern = "```jsonm\\R(.*?)```\\s*```json\\R(.*?)```";
    var examples = Pattern.compile(pattern, Pattern.DOTALL).matcher(readme).results()
        .map(match -> DynamicTest.dynamicTest(match.group(1).lines().findFirst().orElseThrow(),
            () -> assertEquals(SyntaxTest.run(match.group(2)), SyntaxTest.run(match.group(1))))).toList();
    assertEquals(10, examples.size());
    return examples;
  }
}
