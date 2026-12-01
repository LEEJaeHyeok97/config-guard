package io.github.leejaehyeok97.configguard;

import io.github.leejaehyeok97.configguard.compare.CompareOptions;
import io.github.leejaehyeok97.configguard.compare.ConfigComparator;
import io.github.leejaehyeok97.configguard.extract.ExtractionResult;
import io.github.leejaehyeok97.configguard.extract.KeyExtractor;
import io.github.leejaehyeok97.configguard.model.Notice;
import io.github.leejaehyeok97.configguard.model.Report;
import io.github.leejaehyeok97.configguard.model.SourceLocation;
import io.github.leejaehyeok97.configguard.source.ConfigSourceException;
import io.github.leejaehyeok97.configguard.source.ConfigSources;
import io.github.leejaehyeok97.configguard.source.EnvFileReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** core의 진입점. 추출 → 소스 수집 → 비교를 한 번에 한다. CLI와 Gradle 플러그인이 이것만 부른다. */
public final class ConfigGuard {

  private ConfigGuard() {}

  public static Report analyze(AnalysisRequest request) throws IOException, ConfigSourceException {
    ExtractionResult code = KeyExtractor.extract(request.projectDir(), request.javaRoots());
    ConfigSources sources = ConfigSources.load(request.projectDir(), request.resourceRoots());
    Map<String, Set<String>> envVars = new LinkedHashMap<>();
    List<Notice> envNotices = new ArrayList<>();
    for (String profile : request.profiles()) {
      Path file = request.envFiles().get(profile);
      if (file == null) {
        continue;
      }
      EnvFileReader.EnvFile env = EnvFileReader.read(file);
      envVars.put(profile, env.names());
      if (!env.skippedLines().isEmpty()) {
        envNotices.add(
            new Notice(
                Notice.ENV_LINES_SKIPPED,
                profile,
                SourceLocation.relativePath(request.projectDir(), file)
                    + "의 "
                    + lineRanges(env.skippedLines())
                    + "번째 줄을 환경변수 이름으로 읽지 못해 건너뜀 (내용은 출력하지 않음)"));
      }
    }
    CompareOptions options =
        new CompareOptions(
            request.profiles(), envVars, request.ignoreKeys(), request.extraFrameworkPrefixes());
    Report report = ConfigComparator.compare(code, sources, options);
    if (envNotices.isEmpty()) {
      return report;
    }
    List<Notice> notices = new ArrayList<>(envNotices);
    notices.addAll(report.notices());
    return new Report(report.summary(), report.findings(), notices);
  }

  /** [3, 4, 5, 9] → {@code 3~5, 9}. */
  static String lineRanges(List<Integer> lines) {
    StringBuilder out = new StringBuilder();
    int i = 0;
    while (i < lines.size()) {
      int start = lines.get(i);
      int end = start;
      while (i + 1 < lines.size() && lines.get(i + 1) == end + 1) {
        end = lines.get(++i);
      }
      if (!out.isEmpty()) {
        out.append(", ");
      }
      out.append(start == end ? String.valueOf(start) : start + "~" + end);
      i++;
    }
    return out.toString();
  }
}
