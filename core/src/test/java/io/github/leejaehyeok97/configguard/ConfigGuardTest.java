package io.github.leejaehyeok97.configguard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ConfigGuardTest {

  @Test
  void lineRangesCompressConsecutiveLines() {
    assertThat(ConfigGuard.lineRanges(List.of(6))).isEqualTo("6");
    assertThat(ConfigGuard.lineRanges(List.of(3, 4, 5, 9, 11, 12))).isEqualTo("3~5, 9, 11~12");
  }
}
