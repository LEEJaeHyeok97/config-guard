package io.github.leejaehyeok97.configguard.source;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.leejaehyeok97.configguard.Fixtures;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EnvFileReaderTest {

  @Test
  void readsNameListFormat() throws Exception {
    Path file = Fixtures.path("env-placeholder").resolve("deploy/prod.env.keys");

    assertThat(EnvFileReader.read(file).names()).containsExactly("DB_URL", "MAIL_DOMAIN");
  }

  @Test
  void readsDotenvFormatAndDropsValues() throws Exception {
    Path file = Fixtures.path("env-placeholder").resolve("deploy/dev.env");

    assertThat(EnvFileReader.read(file).names())
        .containsExactly("DB_URL", "MAIL_DOMAIN", "DEFAULT_TTL");
  }

  @Test
  void mixedFormatsCommentsAndSecretValues(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("prod.env");
    Files.writeString(
        file,
        """
        # comment
        API_KEY=SUPER_SECRET_VALUE_123
          SPACED = value
        NAME_ONLY # trailing comment
        export EXPORTED=1
        =no-name

        """);

    var env = EnvFileReader.read(file);

    assertThat(env.names()).containsExactly("API_KEY", "SPACED", "NAME_ONLY", "EXPORTED");
    assertThat(env.names().toString()).doesNotContain("SUPER_SECRET_VALUE_123");
    assertThat(env.skippedLines()).containsExactly(6);
  }

  @Test
  void multilineQuotedValuesAreSkippedUntilTheClosingQuote() {
    var env =
        EnvFileReader.parse(
            List.of(
                "TLS_KEY=\"-----BEGIN KEY-----",
                "SUPER_SECRET_VALUE_123",
                "-----END KEY-----\"",
                "SINGLE='first",
                "SUPER_SECRET_VALUE_123'",
                "BACKTICK=`a",
                "SUPER_SECRET_VALUE_123`",
                "ESCAPED=\"he said \\\"hi",
                "SUPER_SECRET_VALUE_123\"",
                "ONE_LINE=\"closed\" # comment",
                "export AFTER = 'x'",
                "LAST"));

    assertThat(env.names())
        .containsExactly("TLS_KEY", "SINGLE", "BACKTICK", "ESCAPED", "ONE_LINE", "AFTER", "LAST");
    assertThat(env.skippedLines()).isEmpty();
  }

  @Test
  void unclosedQuoteDropsTheRestAndReportsLineNumbersOnly() {
    var env =
        EnvFileReader.parse(List.of("OK=1", "BROKEN=\"no end", "SUPER_SECRET_VALUE_123", "NEXT=1"));

    assertThat(env.names()).containsExactly("OK", "BROKEN");
    assertThat(env.skippedLines()).containsExactly(3, 4);
  }

  @Test
  void linesThatAreNotNamesAreSkipped() {
    var env =
        EnvFileReader.parse(
            List.of(
                "GOOD",
                "-----BEGIN KEY-----",
                "MIIBase64+/==",
                "two words",
                "9STARTS_WITH_DIGIT=1",
                "dotted.name=1",
                "GOOD_TOO=a=b"));

    assertThat(env.names()).containsExactly("GOOD", "GOOD_TOO");
    assertThat(env.skippedLines()).containsExactly(2, 3, 4, 5, 6);
  }
}
