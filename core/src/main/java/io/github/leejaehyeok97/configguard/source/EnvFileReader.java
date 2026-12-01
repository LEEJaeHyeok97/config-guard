package io.github.leejaehyeok97.configguard.source;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 환경변수 이름 목록을 읽는다. 두 형식을 한 파일 안에서 섞어 써도 된다.
 *
 * <ul>
 *   <li>.env 형식: {@code KEY=value}. 이름만 취하고 값은 즉시 버린다. 따옴표({@code "}, {@code '}, {@code `})로 감싼 값은
 *       여러 줄이어도 닫는 따옴표까지 값으로 보고 버린다.
 *   <li>이름 목록: 한 줄에 하나 ({@code DB_URL})
 * </ul>
 *
 * <p>{@code #} 주석, 빈 줄, {@code export } 접두어를 허용한다.
 *
 * <p>값이 이름으로 잘못 읽혀 리포트에 나오지 않도록, 이름 형식({@code [A-Za-z_][A-Za-z0-9_]*})에 맞지 않는 줄과 닫히지 않은 따옴표 뒤의 줄은
 * 버리고 줄 번호만 {@link EnvFile#skippedLines()}에 남긴다. 버린 줄의 내용은 어디에도 전달하지 않는다.
 */
public final class EnvFileReader {

  private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  /**
   * 파일 하나를 읽은 결과.
   *
   * @param names 읽은 환경변수 이름 (파일 순서)
   * @param skippedLines 이름으로 읽지 못해 버린 줄 번호 (1부터). 닫히지 않은 따옴표 뒤의 줄도 포함한다.
   */
  public record EnvFile(Set<String> names, List<Integer> skippedLines) {

    public EnvFile {
      names = Collections.unmodifiableSet(new LinkedHashSet<>(names));
      skippedLines = List.copyOf(skippedLines);
    }
  }

  private EnvFileReader() {}

  public static EnvFile read(Path file) throws IOException {
    return parse(Files.readAllLines(file, StandardCharsets.UTF_8));
  }

  static EnvFile parse(List<String> lines) {
    Set<String> names = new LinkedHashSet<>();
    List<Integer> skipped = new ArrayList<>();
    char openQuote = 0;
    List<Integer> insideQuote = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      String raw = lines.get(i);
      int lineNo = i + 1;
      if (openQuote != 0) {
        // 여러 줄 값의 가운데. 내용은 보지 않고 닫는 따옴표만 찾는다.
        insideQuote.add(lineNo);
        if (closingQuote(raw, 0, openQuote) >= 0) {
          openQuote = 0;
          insideQuote.clear();
        }
        continue;
      }
      Line line = parseLine(raw);
      switch (line.kind) {
        case BLANK -> {}
        case INVALID -> skipped.add(lineNo);
        case NAME -> {
          names.add(line.name);
          openQuote = line.unclosedQuote;
        }
      }
    }
    // 파일 끝까지 따옴표가 닫히지 않았다. 그 뒤의 줄은 값인지 이름인지 알 수 없으므로 버린 것으로 알린다.
    skipped.addAll(insideQuote);
    skipped.sort(null);
    return new EnvFile(names, skipped);
  }

  private enum Kind {
    BLANK,
    INVALID,
    NAME
  }

  private record Line(Kind kind, String name, char unclosedQuote) {}

  private static Line parseLine(String rawLine) {
    String line = rawLine.strip();
    if (line.isEmpty() || line.startsWith("#")) {
      return new Line(Kind.BLANK, "", (char) 0);
    }
    if (line.startsWith("export ")) {
      line = line.substring("export ".length()).strip();
    }
    int end = 0;
    while (end < line.length() && line.charAt(end) != '=' && !isSpace(line.charAt(end))) {
      end++;
    }
    String name = line.substring(0, end);
    String rest = line.substring(end).stripLeading();
    if (!NAME.matcher(name).matches()) {
      return new Line(Kind.INVALID, "", (char) 0);
    }
    if (rest.isEmpty() || rest.startsWith("#")) {
      return new Line(Kind.NAME, name, (char) 0);
    }
    if (!rest.startsWith("=")) {
      // "NAME 다른 내용"은 이름 목록 형식도 .env 형식도 아니다.
      return new Line(Kind.INVALID, "", (char) 0);
    }
    // 이름 뒤(= 이후의 값)는 따옴표가 닫혔는지만 보고 버린다.
    String value = rest.substring(1).stripLeading();
    char quote = value.isEmpty() ? 0 : value.charAt(0);
    if (quote == '"' || quote == '\'' || quote == '`') {
      boolean closed = closingQuote(value, 1, quote) >= 0;
      return new Line(Kind.NAME, name, closed ? (char) 0 : quote);
    }
    return new Line(Kind.NAME, name, (char) 0);
  }

  /** {@code from}부터 닫는 따옴표의 위치. 큰따옴표 안에서는 {@code \"}를 건너뛴다. 없으면 -1. */
  private static int closingQuote(String s, int from, char quote) {
    for (int i = from; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (quote == '"' && ch == '\\') {
        i++;
        continue;
      }
      if (ch == quote) {
        return i;
      }
    }
    return -1;
  }

  private static boolean isSpace(char ch) {
    return Character.isWhitespace(ch);
  }
}
