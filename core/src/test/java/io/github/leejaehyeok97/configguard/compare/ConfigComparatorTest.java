package io.github.leejaehyeok97.configguard.compare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.leejaehyeok97.configguard.extract.ExtractionResult;
import io.github.leejaehyeok97.configguard.model.Finding;
import io.github.leejaehyeok97.configguard.model.Report;
import io.github.leejaehyeok97.configguard.model.RequiredKey;
import io.github.leejaehyeok97.configguard.model.Requirement;
import io.github.leejaehyeok97.configguard.model.SourceLocation;
import io.github.leejaehyeok97.configguard.model.SuggestionKind;
import io.github.leejaehyeok97.configguard.source.ConfigSources;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigComparatorTest {

  @TempDir Path dir;
  private ConfigSources sources;

  @BeforeEach
  void setUp() throws Exception {
    Path resources = Files.createDirectories(dir.resolve("src/main/resources"));
    Files.writeString(
        resources.resolve("application.yml"),
        """
        base.url: https://example.test
        app.link: ${base.url}/x
        resilience4j.retry.max: 3
        legacy.flag: true
        spring.application.name: demo
        """);
    sources = ConfigSources.load(dir, List.of(resources));
  }

  private static RequiredKey key(String name, Requirement requirement) {
    return new RequiredKey(name, requirement, new SourceLocation("A.java", 1), "test");
  }

  private Report compare(List<RequiredKey> keys, CompareOptions options) {
    return ConfigComparator.compare(new ExtractionResult(keys, List.of()), sources, options);
  }

  private static List<String> lines(Report report) {
    return report.findings().stream()
        .map(f -> f.profile() + " " + f.ruleId() + " " + f.key())
        .toList();
  }

  @Test
  void ignoreGlobsAndExtraFrameworkPrefixes() {
    var options =
        new CompareOptions(
            List.of("prod"),
            Map.of(),
            List.of("missing.*", "legacy.?lag"),
            List.of("resilience4j"));

    Report report =
        compare(
            List.of(
                key("missing.one", Requirement.REQUIRED), key("app.link", Requirement.OPTIONAL)),
            options);

    assertThat(lines(report)).isEmpty();
  }

  @Test
  void placeholderReferencesCountAsUsageAndEnvVarsProvideKeys() {
    var options =
        new CompareOptions(
            List.of("prod"), Map.of("prod", Set.of("PAYMENT_APIKEY")), List.of(), List.of());

    Report report =
        compare(
            List.of(
                key("payment.api-key", Requirement.REQUIRED),
                key("app.link", Requirement.OPTIONAL)),
            options);

    assertThat(lines(report))
        .containsExactly("* CG004 legacy.flag", "* CG004 resilience4j.retry.max");
    assertThat(report.notices()).isEmpty();
  }

  @Test
  void strongestRequirementWinsAndSuggestionsPointToProfileFile() {
    var options =
        new CompareOptions(
            List.of("staging"),
            Map.of(),
            List.of("base.*", "app.*", "legacy.*", "resilience4j.*"),
            List.of());

    Report report =
        compare(
            List.of(
                key("feature.x", Requirement.OPTIONAL),
                key("feature.X", Requirement.CONDITIONAL),
                key("feature.x", Requirement.REQUIRED)),
            options);

    assertThat(report.findings()).hasSize(1);
    Finding finding = report.findings().get(0);
    assertThat(finding.ruleId()).isEqualTo("CG001");
    assertThat(finding.suggestions())
        .extracting(s -> s.kind() + " " + s.file() + " " + s.target())
        .containsExactly(
            SuggestionKind.ADD_YAML_KEY + " src/main/resources/application-staging.yml feature.x",
            SuggestionKind.ADD_ENV_VAR + " null FEATURE_X");
    assertThat(report.notices()).singleElement().extracting(n -> n.profile()).isEqualTo("staging");
  }

  @Test
  void suggestedFileForDefaultProfileIsTheBaseFile() {
    assertThat(sources.suggestedFile("default")).isEqualTo("src/main/resources/application.yml");
  }

  @Test
  void requiresAtLeastOneProfile() {
    assertThatThrownBy(() -> new CompareOptions(List.of(), Map.of(), List.of(), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private Report compareProfiles(
      List<String> profiles, Map<String, Set<String>> env, List<String> ignore) throws Exception {
    Path resources = dir.resolve("src/main/resources");
    Files.writeString(
        resources.resolve("application-dev.yml"),
        """
        cache.ttl: 60
        hosts: [a, b, c]
        legacy.dev-only: true
        """);
    Files.writeString(
        resources.resolve("application-prod.yml"),
        """
        hosts: [a]
        """);
    sources = ConfigSources.load(dir, List.of(resources));
    return compare(List.of(), new CompareOptions(profiles, env, ignore, List.of()));
  }

  private static Finding drift(Report report, String key) {
    return report.findings().stream()
        .filter(f -> f.ruleId().equals("CG006") && f.key().equals(key))
        .findFirst()
        .orElseThrow();
  }

  private static List<String> driftLines(Report report) {
    return lines(report).stream().filter(l -> l.contains(" CG006 ")).toList();
  }

  @Test
  void profileDriftNeedsAtLeastTwoProfiles() throws Exception {
    assertThat(driftLines(compareProfiles(List.of("dev"), Map.of(), List.of()))).isEmpty();
  }

  @Test
  void profileDriftReportsKeysOnlyOtherProfilesHave() throws Exception {
    Report report =
        compareProfiles(
            List.of("dev", "prod"),
            Map.of("dev", Set.of("REDIS_PASSWORD"), "prod", Set.of("SPRING_PROFILES_ACTIVE")),
            List.of("legacy.*"));

    assertThat(driftLines(report))
        .containsExactly("prod CG006 cache.ttl", "prod CG006 redis.password");
    Finding fromYaml = drift(report, "cache.ttl");
    assertThat(fromYaml.message()).isEqualTo("dev에는 있지만 prod에는 없음");
    assertThat(fromYaml.location()).hasToString("src/main/resources/application-dev.yml:1");
    assertThat(fromYaml.suggestions())
        .singleElement()
        .satisfies(
            s -> {
              assertThat(s.kind()).isEqualTo(SuggestionKind.ADD_YAML_KEY);
              assertThat(s.file()).isEqualTo("src/main/resources/application-prod.yml");
            });
    Finding fromEnv = drift(report, "redis.password");
    assertThat(fromEnv.message()).isEqualTo("dev에는 환경변수 REDIS_PASSWORD로 있지만 prod에는 없음");
    assertThat(fromEnv.location()).isNull();
    assertThat(fromEnv.suggestions())
        .singleElement()
        .satisfies(
            s -> {
              assertThat(s.kind()).isEqualTo(SuggestionKind.ADD_ENV_VAR);
              assertThat(s.target()).isEqualTo("REDIS_PASSWORD");
            });
  }

  @Test
  void profileWithoutEnvFileIsNotComparedOnEnvOnlyKeys() throws Exception {
    Report report =
        compareProfiles(
            List.of("dev", "prod", "stage"), Map.of("dev", Set.of("REDIS_PASSWORD")), List.of());

    // stage와 prod는 환경변수 목록이 없으므로 redis.password(dev의 환경변수)는 모른다.
    // 설정 파일 키는 비교한다. 여러 프로필에 있으면 한 Finding에 모은다.
    assertThat(driftLines(report))
        .containsExactly(
            "prod CG006 cache.ttl",
            "prod CG006 legacy.dev-only",
            "stage CG006 cache.ttl",
            "stage CG006 hosts",
            "stage CG006 legacy.dev-only");
    assertThat(drift(report, "hosts").message()).isEqualTo("dev, prod에는 있지만 stage에는 없음");
  }

  @Test
  void collapseListKeepsOnlyTheListItself() {
    assertThat(ProfileDrift.collapseList("a.list[0].b")).isEqualTo("a.list");
    assertThat(ProfileDrift.collapseList("a.map[x.y].b")).isEqualTo("a.map[x.y].b");
    assertThat(ProfileDrift.collapseList("a.map[x][2]")).isEqualTo("a.map[x]");
    assertThat(ProfileDrift.collapseList("a[]")).isEqualTo("a[]");
    assertThat(ProfileDrift.collapseList("a[1")).isEqualTo("a[1");
    assertThat(ProfileDrift.collapseList("plain.key")).isEqualTo("plain.key");
  }
}
