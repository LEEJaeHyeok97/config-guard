package io.github.leejaehyeok97.configguard.compare;

import io.github.leejaehyeok97.configguard.model.Finding;
import io.github.leejaehyeok97.configguard.model.ProvidedKey;
import io.github.leejaehyeok97.configguard.model.Rule;
import io.github.leejaehyeok97.configguard.model.Severity;
import io.github.leejaehyeok97.configguard.model.SourceLocation;
import io.github.leejaehyeok97.configguard.model.Suggestion;
import io.github.leejaehyeok97.configguard.model.SuggestionKind;
import io.github.leejaehyeok97.configguard.normalize.RelaxedNames;
import io.github.leejaehyeok97.configguard.source.ConfigSources;
import io.github.leejaehyeok97.configguard.source.EffectiveConfig;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * CG006: 프로필끼리 제공 키를 비교한다 (명세 6.5). 한 프로필에는 있고 다른 프로필에는 없는 키를, 없는 쪽 프로필에 WARNING으로 보고한다.
 *
 * <p>프로필이 제공하는 키 = 유효 설정 키 ∪ 환경변수 이름을 relaxed binding으로 바꾼 키. 다음은 비교하지 않는다.
 *
 * <ul>
 *   <li>그 프로필 설정 값의 {@code ${ENV}}가 참조하는 환경변수. 그 값을 받는 설정 키 쪽에서 비교된다.
 *   <li>프로필 활성화 키({@code spring.profiles.*}, {@code spring.config.activate.*}). 프로필마다 다른 것이 정상이다.
 *   <li>리스트 원소. {@code a.list[0].b}는 {@code a.list}로 묶어 리스트가 있는지만 본다.
 *   <li>환경변수 목록 파일이 없는 프로필에 대한 "환경변수로만 제공되는 키" (모르는 것이므로).
 * </ul>
 */
final class ProfileDrift {

  private static final List<String> STRUCTURAL_PREFIXES =
      List.of("spring.profiles", "spring.config.activate");

  /** 프로필 하나에서 키 하나를 어디서 제공하는지. {@code envName}이 null이면 설정 파일. */
  private record Source(String key, @Nullable SourceLocation location, @Nullable String envName) {

    boolean fromEnv() {
      return envName != null;
    }
  }

  /** 대상 프로필에 없는 키 하나: 처음 발견한 제공 위치와, 그 키를 가진 프로필들. */
  private static final class Missing {
    final Source source;
    final List<String> having = new ArrayList<>();

    Missing(Source source) {
      this.source = source;
    }
  }

  private ProfileDrift() {}

  /**
   * @param existing 이미 나온 Finding. 같은 프로필·같은 키의 CG001/CG002/CG003이 있으면 중복 보고하지 않는다.
   */
  static List<Finding> find(
      List<String> profiles,
      ConfigSources sources,
      Map<String, Set<String>> envVarsByProfile,
      KeyFilters filters,
      List<Finding> existing) {
    if (profiles.size() < 2) {
      return List.of();
    }
    List<Map<String, Source>> provided = new ArrayList<>();
    for (String profile : profiles) {
      provided.add(
          providedKeys(sources.effective(profile), envVarsByProfile.get(profile), filters));
    }
    Set<String> alreadyReported = alreadyReported(existing);
    List<Finding> out = new ArrayList<>();
    for (int t = 0; t < profiles.size(); t++) {
      String target = profiles.get(t);
      boolean targetHasEnv = envVarsByProfile.containsKey(target);
      Map<String, Source> mine = provided.get(t);
      Map<String, Missing> missing = new TreeMap<>();
      for (int o = 0; o < profiles.size(); o++) {
        if (o == t) {
          continue;
        }
        for (var entry : provided.get(o).entrySet()) {
          String match = entry.getKey();
          Source source = entry.getValue();
          if (mine.containsKey(match)
              || (source.fromEnv() && !targetHasEnv)
              || alreadyReported.contains(target + " " + match)) {
            continue;
          }
          missing.computeIfAbsent(match, k -> new Missing(source)).having.add(profiles.get(o));
        }
      }
      for (Missing m : missing.values()) {
        out.add(finding(target, m.having, m.source, sources.suggestedFile(target)));
      }
    }
    return out;
  }

  private static Map<String, Source> providedKeys(
      EffectiveConfig config, @Nullable Set<String> env, KeyFilters filters) {
    Map<String, Source> keys = new LinkedHashMap<>();
    List<ProvidedKey> sorted =
        config.keys().values().stream()
            .sorted(Comparator.comparing(ProvidedKey::canonicalKey))
            .toList();
    for (ProvidedKey key : sorted) {
      String collapsed = collapseList(key.canonicalKey());
      if (isCompared(collapsed, filters)) {
        keys.putIfAbsent(
            RelaxedNames.matchKey(collapsed), new Source(collapsed, key.location(), null));
      }
    }
    if (env == null) {
      return keys;
    }
    // ${FCM_KEY}처럼 이름 그대로 참조하거나, ${fcm.key}처럼 relaxed binding으로 참조하는 환경변수.
    Set<String> referenced = new HashSet<>(config.referencedPlaceholders());
    Set<String> referencedKeys = new HashSet<>();
    referenced.forEach(n -> referencedKeys.add(RelaxedNames.matchKey(n)));
    for (String name : env.stream().sorted().toList()) {
      String asKey = RelaxedNames.fromEnvVar(name);
      if (referenced.contains(name) || referencedKeys.contains(RelaxedNames.matchKey(asKey))) {
        continue;
      }
      String collapsed = collapseList(asKey);
      if (!collapsed.isEmpty() && isCompared(collapsed, filters)) {
        keys.putIfAbsent(RelaxedNames.matchKey(collapsed), new Source(collapsed, null, name));
      }
    }
    return keys;
  }

  private static boolean isCompared(String key, KeyFilters filters) {
    if (filters.isIgnored(key)) {
      return false;
    }
    return STRUCTURAL_PREFIXES.stream().noneMatch(p -> RelaxedNames.isSelfOrAncestor(p, key));
  }

  /** 첫 숫자 인덱스 앞까지만 남긴다. {@code a.list[0].b} → {@code a.list}. 맵 키({@code [x.y]})는 그대로 둔다. */
  static String collapseList(String key) {
    int i = key.indexOf('[');
    while (i >= 0) {
      int close = key.indexOf(']', i);
      if (close > i + 1 && key.substring(i + 1, close).chars().allMatch(Character::isDigit)) {
        return key.substring(0, i);
      }
      i = close < 0 ? -1 : key.indexOf('[', close);
    }
    return key;
  }

  /** "프로필 비교키" 집합. CG002는 환경변수 이름이라 relaxed binding 키로 바꿔서 넣는다. */
  private static Set<String> alreadyReported(List<Finding> existing) {
    Set<String> result = new HashSet<>();
    for (Finding f : existing) {
      String key =
          f.ruleId().equals(Rule.MISSING_ENV_VAR.id()) ? RelaxedNames.fromEnvVar(f.key()) : f.key();
      if (f.ruleId().equals(Rule.MISSING_KEY.id())
          || f.ruleId().equals(Rule.MISSING_ENV_VAR.id())
          || f.ruleId().equals(Rule.CONDITIONAL_KEY.id())) {
        result.add(f.profile() + " " + RelaxedNames.matchKey(collapseList(key)));
      }
    }
    return result;
  }

  private static Finding finding(
      String target, List<String> having, Source source, String suggestedFile) {
    String others = String.join(", ", having);
    String message;
    List<Suggestion> suggestions;
    if (source.envName() != null) {
      message = others + "에는 환경변수 " + source.envName() + "로 있지만 " + target + "에는 없음";
      suggestions = List.of(new Suggestion(SuggestionKind.ADD_ENV_VAR, null, source.envName()));
    } else {
      message = others + "에는 있지만 " + target + "에는 없음";
      suggestions =
          List.of(new Suggestion(SuggestionKind.ADD_YAML_KEY, suggestedFile, source.key()));
    }
    return new Finding(
        Rule.PROFILE_DRIFT.id(),
        Severity.WARNING,
        target,
        source.key(),
        source.location(),
        message,
        suggestions);
  }
}
