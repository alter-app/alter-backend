package com.dreamteam.alter.common.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RegionNameUtil {

    // 역삼1동, 상계3·4동처럼 법정동 이름 뒤에 번호가 붙은 행정동
    private static final Pattern NUMBERED_ADMINISTRATIVE_DONG = Pattern.compile("^(.+?)\\d+(?:[·.]\\d+)*동$");

    /**
     * 번호가 붙은 행정동 이름을 번호를 뺀 법정동 이름으로 바꾼다. 해당하지 않으면 그대로 돌려준다.
     * 공고 지역 필터는 SGIS 행정동 이름을 받지만, 업장 주소에는 법정동이 저장된 경우가 있어 둘을 함께 찾는 데 쓴다.
     */
    public static String toLegalDongName(String administrativeDong) {
        Matcher matcher = NUMBERED_ADMINISTRATIVE_DONG.matcher(administrativeDong);
        return matcher.matches() ? matcher.group(1) + "동" : administrativeDong;
    }
}
