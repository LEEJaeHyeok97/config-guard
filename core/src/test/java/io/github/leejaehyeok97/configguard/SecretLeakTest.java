package io.github.leejaehyeok97.configguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.leejaehyeok97.configguard.model.Notice;
import io.github.leejaehyeok97.configguard.model.Report;
import io.github.leejaehyeok97.configguard.report.ConsoleRenderer;
import io.github.leejaehyeok97.configguard.report.JsonRenderer;
import io.github.leejaehyeok97.configguard.report.MarkdownRenderer;
import io.github.leejaehyeok97.configguard.report.ReportSchemaAssert;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 명세 6.6 보안 규칙: 어떤 출력에도 설정 값을 포함하지 않는다. secret-leak fixture는 yml·properties·.env 값과 {@code @Value}
 * 기본값에 같은 더미 secret을 넣는다.
 */
class SecretLeakTest {

  @Test
  void fixtureReallyContainsTheSecretInEverySource() throws Exception {
    var project = Fixtures.path("secret-leak");
    for (String file :
        new String[] {
          "src/main/resources/application-prod.yml",
          "src/main/resources/application.properties",
          "deploy/prod.env",
          "src/main/java/com/example/SecretConsumer.java"
        }) {
      assertThat(Files.readString(project.resolve(file))).contains(FixtureTest.SECRET);
    }
  }

  @Test
  void noOutputContainsTheSecret() throws Exception {
    Report report = FixtureTest.analyze("secret-leak");

    assertThat(report.findings()).isNotEmpty();
    assertThat(ConsoleRenderer.render(report)).doesNotContain(FixtureTest.SECRET);
    assertThat(MarkdownRenderer.render(report)).doesNotContain(FixtureTest.SECRET);
    assertThat(JsonRenderer.render(report)).doesNotContain(FixtureTest.SECRET);
    assertThat(report.toString()).doesNotContain(FixtureTest.SECRET);
  }

  /** 0.2.0 버그: 따옴표로 감싼 여러 줄 값의 본문 줄을 환경변수 이름으로 읽어, CG006(한 프로필에만 있는 환경변수)으로 리포트에 출력했다. */
  @Test
  void multilineEnvValuesNeverReachTheReport(@TempDir Path project) throws Exception {
    Path resources = Files.createDirectories(project.resolve("src/main/resources"));
    Files.writeString(resources.resolve("application.yml"), "app.name: demo\n");
    Path dev = Files.writeString(project.resolve("dev.env"), "SHARED=1\n");
    Path prod =
        Files.writeString(
            project.resolve("prod.env"),
            """
            SHARED=1
            TLS_KEY="-----BEGIN KEY-----
            SUPER_SECRET_VALUE_123
            -----END KEY-----"
            BROKEN='SUPER_SECRET_VALUE_123
            SUPER_SECRET_VALUE_123
            """);

    Report report =
        ConfigGuard.analyze(
            AnalysisRequest.standard(
                project,
                List.of("dev", "prod"),
                Map.of("dev", dev, "prod", prod),
                List.of(),
                List.of()));

    assertThat(report.findings())
        .extracting(f -> f.profile() + " " + f.ruleId() + " " + f.key())
        .contains("dev CG006 tls.key", "dev CG006 broken");
    assertThat(report.notices())
        .extracting(Notice::code, Notice::profile, Notice::message)
        .contains(
            tuple(
                Notice.ENV_LINES_SKIPPED,
                "prod",
                "prod.env의 6번째 줄을 환경변수 이름으로 읽지 못해 건너뜀 (내용은 출력하지 않음)"));
    for (String output :
        List.of(
            ConsoleRenderer.render(report),
            MarkdownRenderer.render(report),
            JsonRenderer.render(report),
            report.toString())) {
      assertThat(output.toLowerCase(Locale.ROOT))
          .doesNotContain(FixtureTest.SECRET.toLowerCase(Locale.ROOT))
          .doesNotContain("secret.value");
    }
    ReportSchemaAssert.assertValid(JsonRenderer.render(report));
  }
}
