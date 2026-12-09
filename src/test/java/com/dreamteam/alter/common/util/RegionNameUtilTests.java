package com.dreamteam.alter.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("RegionNameUtil 테스트")
class RegionNameUtilTests {

    @ParameterizedTest
    @CsvSource({"역삼1동,역삼동", "고척2동,고척동", "신정10동,신정동", "상계3·4동,상계동", "중계2.3동,중계동"})
    void 번호가_붙은_행정동은_번호를_뺀_법정동_이름으로_바꾼다(String administrativeDong, String expected) {
        assertThat(RegionNameUtil.toLegalDongName(administrativeDong)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"역삼동", "서교동", "면목본동", "종로1·2·3·4가동", "1동", "장안읍", "기장면"})
    void 번호로_끝나는_행정동이_아니면_그대로_둔다(String name) {
        assertThat(RegionNameUtil.toLegalDongName(name)).isEqualTo(name);
    }
}
