package com.dreamteam.alter.adapter.inbound.general.posting.dto;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;
import org.springdoc.core.annotations.ParameterObject;

import java.time.LocalTime;
import java.time.DayOfWeek;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@ParameterObject
@Schema(description = "사용자 공고 목록 조회 필터 DTO")
public class PostingListFilterDto {

    @Parameter(description = "시/도 (province)")
    private String province;

    @Parameter(description = "시/군/구 (district)")
    private String district;

    @Parameter(description = "읍/면/동 (town) — 번호가 붙은 행정동(예: 역삼1동)이면 번호를 뺀 법정동(역삼동)으로 저장된 업장도 함께 찾는다")
    private String town;

    @Parameter(description = "업종 ID 목록 (businessTypeIds) — 다중 선택 시 OR 조건")
    private List<Long> businessTypeIds;

    @Parameter(description = "최소 급여")
    private Integer minPayAmount;

    @Parameter(description = "최대 급여")
    private Integer maxPayAmount;

    @Parameter(description = "근무 시작 시간 — 혼자 보내면 이 시각 이후에 시작하는 일정과 시각만 비교해 일치. endTime과 함께 보내면 일정이 두 시각 사이에 모두 들어가야 일치하며, endTime보다 늦으면 다음 날로 넘어가는 야간 시간대(예: 21:00~07:00)로 본다. endTime과 같으면 400")
    private LocalTime startTime;

    @Parameter(description = "근무 종료 시간 — 혼자 보내면 이 시각 이전에 끝나는 일정과 시각만 비교해 일치(다음 날 끝나는 22:00~06:00 일정도 06:00으로 비교). startTime과 함께 보내면 startTime 설명을 따른다")
    private LocalTime endTime;

    @Parameter(description = "근무 요일 목록 — 선택 요일 중 하나와 시간 조건이 같은 일정에서 일치. 다음 날로 넘어가는 일정도 시작 요일 기준")
    private List<DayOfWeek> workingDays;

    @Parameter(description = "급여순 정렬 여부")
    private Boolean payAmountSort;

    @Parameter(description = "검색 키워드 (공고 제목 또는 업장명, 대소문자 무시, 앞뒤 공백 제거; 생략하거나 공백만 있으면 전체 조회)")
    private String searchKeyword;
}
