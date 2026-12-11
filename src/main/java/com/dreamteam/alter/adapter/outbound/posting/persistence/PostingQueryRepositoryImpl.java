package com.dreamteam.alter.adapter.outbound.posting.persistence;

import com.dreamteam.alter.adapter.inbound.common.dto.CoordinateDto;
import com.dreamteam.alter.adapter.inbound.common.dto.CursorDto;
import com.dreamteam.alter.adapter.inbound.common.dto.CursorPageRequest;
import com.dreamteam.alter.adapter.inbound.general.posting.dto.PostingListFilterDto;
import com.dreamteam.alter.adapter.inbound.general.posting.dto.PostingMapListFilterDto;
import com.dreamteam.alter.adapter.inbound.general.posting.dto.PostingMapMarkerFilterDto;
import com.dreamteam.alter.adapter.outbound.posting.persistence.readonly.*;
import com.dreamteam.alter.adapter.inbound.manager.posting.dto.ManagerPostingListFilterDto;
import com.dreamteam.alter.common.util.RegionNameUtil;
import com.dreamteam.alter.domain.posting.entity.*;
import com.dreamteam.alter.domain.posting.port.outbound.PostingQueryRepository;
import com.dreamteam.alter.domain.posting.type.PostingSortType;
import com.dreamteam.alter.domain.posting.type.PostingStatus;
import com.dreamteam.alter.domain.user.entity.QUserFavoritePosting;
import com.dreamteam.alter.domain.user.entity.ManagerUser;
import com.dreamteam.alter.domain.user.entity.User;
import com.dreamteam.alter.domain.workspace.entity.QBusinessType;
import com.dreamteam.alter.domain.workspace.entity.QWorkspace;
import com.querydsl.core.types.OrderSpecifier;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.querydsl.jpa.JPAExpressions;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class PostingQueryRepositoryImpl implements PostingQueryRepository {

    private static final int MARKER_MAX_COUNT = 50;

    /**
     * PostgreSQL 은 FOR UPDATE 에 대기 시간 문법이 없어 jakarta.persistence.lock.timeout 힌트가 무시된다.
     * 트랜잭션 로컬 lock_timeout 으로 5초 상한을 강제한다. (H2 에서는 동작하지 않는 구문)
     */
    private static final String LOCK_TIMEOUT_STATEMENT = "SET LOCAL lock_timeout = '5s'";

    private final JPAQueryFactory queryFactory;
    private final EntityManager entityManager;

    @Override
    public Optional<Posting> findByManagerAndIdWithPessimisticLock(Long postingId, ManagerUser managerUser) {
        QPosting posting = QPosting.posting;
        QWorkspace workspace = QWorkspace.workspace;
        entityManager.createNativeQuery(LOCK_TIMEOUT_STATEMENT).executeUpdate();
        // 공고 행만 잠가 지원서 생성과 직렬화하고, 소유권은 EXISTS로 검증한다.
        return Optional.ofNullable(queryFactory.selectFrom(posting)
            .where(posting.id.eq(postingId), JPAExpressions.selectOne().from(workspace)
                .where(workspace.id.eq(posting.workspace.id), workspace.managerUser.eq(managerUser)).exists())
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .fetchOne());
    }

    @Override
    public long getCountOfPostings(PostingListFilterDto filter) {
        QPosting qPosting = QPosting.posting;
        QPostingSchedule qPostingSchedule = QPostingSchedule.postingSchedule;
        QWorkspace qWorkspace = QWorkspace.workspace;

        Long count = queryFactory
            .select(qPosting.countDistinct())
            .from(qPosting)
            .leftJoin(qPosting.schedules, qPostingSchedule)
            .on(qPostingSchedule.status.ne(PostingStatus.DELETED))
            .leftJoin(qPosting.workspace, qWorkspace)
            .where(
                qPosting.status.eq(PostingStatus.OPEN),
                eqProvince(qWorkspace, filter.getProvince()),
                eqDistrict(qWorkspace, filter.getDistrict()),
                eqTown(qWorkspace, filter.getTown()),
                businessTypeIn(qWorkspace, filter.getBusinessTypeIds()),
                gtePayAmount(qPosting, filter.getMinPayAmount()),
                ltePayAmount(qPosting, filter.getMaxPayAmount()),
                scheduleTimeWithin(qPostingSchedule, filter.getStartTime(), filter.getEndTime()),
                workingDaysIn(qPostingSchedule, filter.getWorkingDays()),
                containsSearchKeyword(qPosting, qWorkspace, filter.getSearchKeyword())
            )
            .fetchOne();

        return ObjectUtils.isEmpty(count) ? 0 : count;
    }

    @Override
    public long getCountOfPostingMapList(PostingMapListFilterDto filter) {
        QPosting qPosting = QPosting.posting;
        QWorkspace qWorkspace = QWorkspace.workspace;

        Long count = queryFactory
            .select(qPosting.countDistinct())
            .from(qPosting)
            .leftJoin(qPosting.workspace, qWorkspace)
            .where(
                qPosting.status.eq(PostingStatus.OPEN),
                withinBounds(qWorkspace, filter.getCoordinate1(), filter.getCoordinate2()),
                containsSearchKeyword(qPosting, qWorkspace, filter.getSearchKeyword())
            )
            .fetchOne();

        return ObjectUtils.isEmpty(count) ? 0 : count;
    }

    @Override
    public List<PostingListResponse> getPostingsWithCursor(CursorPageRequest<CursorDto> request, PostingListFilterDto filter, User user) {
        QPosting qPosting = QPosting.posting;
        QPostingSchedule qPostingSchedule = QPostingSchedule.postingSchedule;
        QWorkspace qWorkspace = QWorkspace.workspace;
        QUserFavoritePosting qUserFavoritePosting = QUserFavoritePosting.userFavoritePosting;

        List<Long> postingIds = queryFactory
            .select(qPosting.id)
            .from(qPosting)
            .leftJoin(qPosting.schedules, qPostingSchedule)
            .on(qPostingSchedule.status.ne(PostingStatus.DELETED))
            .leftJoin(qPosting.workspace, qWorkspace)
            .where(
                qPosting.status.eq(PostingStatus.OPEN),
                cursorConditions(qPosting, request.cursor(), filter.getPayAmountSort()),
                eqProvince(qWorkspace, filter.getProvince()),
                eqDistrict(qWorkspace, filter.getDistrict()),
                eqTown(qWorkspace, filter.getTown()),
                businessTypeIn(qWorkspace, filter.getBusinessTypeIds()),
                gtePayAmount(qPosting, filter.getMinPayAmount()),
                ltePayAmount(qPosting, filter.getMaxPayAmount()),
                scheduleTimeWithin(qPostingSchedule, filter.getStartTime(), filter.getEndTime()),
                workingDaysIn(qPostingSchedule, filter.getWorkingDays()),
                containsSearchKeyword(qPosting, qWorkspace, filter.getSearchKeyword())
            )
            .groupBy(qPosting.id, qPosting.payAmount, qPosting.createdAt)
            .orderBy(getOrderSpecifiers(qPosting, filter.getPayAmountSort()))
            .limit(request.pageSize())
            .fetch();

        if (ObjectUtils.isEmpty(postingIds)) {
            return Collections.emptyList();
        }

        List<Posting> postings = queryFactory
            .selectFrom(qPosting)
            .leftJoin(qPosting.schedules, qPostingSchedule).fetchJoin()
            .leftJoin(qPostingSchedule.workingDays).fetchJoin()
            .leftJoin(qPosting.workspace, qWorkspace).fetchJoin()
            .leftJoin(qWorkspace.businessType, QBusinessType.businessType).fetchJoin()
            .where(qPosting.id.in(postingIds))
            .orderBy(getOrderSpecifiers(qPosting, filter.getPayAmountSort()))
            .distinct()
            .fetch();

        Set<Long> scrappedPostingIds =
            new HashSet<>(queryFactory.select(qUserFavoritePosting.posting.id)
                .from(qUserFavoritePosting)
                .where(
                    qUserFavoritePosting.user.eq(user),
                    qUserFavoritePosting.posting.id.in(postingIds)
                )
                .fetch());

        return postings.stream()
            .map(
                posting -> PostingListResponse.of(
                    posting,
                    scrappedPostingIds.contains(posting.getId())
                )
            )
            .toList();
    }

    @Override
    public List<PostingListResponse> getPostingMapListWithCursor(CursorPageRequest<CursorDto> request, PostingMapListFilterDto filter, User user) {
        QPosting qPosting = QPosting.posting;
        QPostingSchedule qPostingSchedule = QPostingSchedule.postingSchedule;
        QWorkspace qWorkspace = QWorkspace.workspace;
        QUserFavoritePosting qUserFavoritePosting = QUserFavoritePosting.userFavoritePosting;

        // getPostingMapMarkers와 동일한 좌표 기준으로 공고 목록을 커서 페이징으로 조회
        List<Long> postingIds = queryFactory
            .select(qPosting.id)
            .from(qPosting)
            .leftJoin(qPosting.workspace, qWorkspace)
            .where(
                qPosting.status.eq(PostingStatus.OPEN),
                cursorConditionsForMapList(qPosting, request.cursor(), filter.getSortType()),
                withinBounds(qWorkspace, filter.getCoordinate1(), filter.getCoordinate2()),
                containsSearchKeyword(qPosting, qWorkspace, filter.getSearchKeyword())
            )
            .orderBy(getOrderSpecifiersForMapList(qPosting, filter.getSortType()))
            .limit(request.pageSize())
            .fetch();

        if (ObjectUtils.isEmpty(postingIds)) {
            return Collections.emptyList();
        }

        List<Posting> postings = queryFactory
            .selectFrom(qPosting)
            .leftJoin(qPosting.schedules, qPostingSchedule).fetchJoin()
            .leftJoin(qPostingSchedule.workingDays).fetchJoin()
            .leftJoin(qPosting.workspace, qWorkspace).fetchJoin()
            .leftJoin(qWorkspace.businessType, QBusinessType.businessType).fetchJoin()
            .where(qPosting.id.in(postingIds))
            .orderBy(getOrderSpecifiersForMapList(qPosting, filter.getSortType()))
            .distinct()
            .fetch();

        Set<Long> scrappedPostingIds =
            new HashSet<>(queryFactory.select(qUserFavoritePosting.posting.id)
                .from(qUserFavoritePosting)
                .where(
                    qUserFavoritePosting.user.eq(user),
                    qUserFavoritePosting.posting.id.in(postingIds)
                )
                .fetch());

        return postings.stream()
            .map(
                posting -> PostingListResponse.of(
                    posting,
                    scrappedPostingIds.contains(posting.getId())
                )
            )
            .toList();
    }

    @Override
    public List<PostingListForMapMarkerResponse> getPostingListForMapMarker(PostingMapMarkerFilterDto filter) {
        QPosting qPosting = QPosting.posting;
        QWorkspace qWorkspace = QWorkspace.workspace;

        List<PostingListForMapMarkerResponse> results = queryFactory.select(
                Projections.constructor(
                    PostingListForMapMarkerResponse.class,
                    qWorkspace.id,
                    qWorkspace.latitude,
                    qWorkspace.longitude
                )

            )
            .from(qPosting)
            .leftJoin(qPosting.workspace, qWorkspace)
            .where(
                qPosting.status.eq(PostingStatus.OPEN),
                withinBounds(qWorkspace, filter.getCoordinate1(), filter.getCoordinate2())
            )
            .groupBy(qWorkspace.id, qWorkspace.businessName, qWorkspace.latitude, qWorkspace.longitude)
            .orderBy(qWorkspace.id.asc())
            .limit(MARKER_MAX_COUNT)
            .fetch();

        if (ObjectUtils.isEmpty(results)) {
            return Collections.emptyList();
        }

        return results;
    }

    @Override
    public List<PostingListResponse> getWorkspacePostingList(Long workspaceId, User user) {
        QPosting qPosting = QPosting.posting;
        QPostingSchedule qPostingSchedule = QPostingSchedule.postingSchedule;
        QWorkspace qWorkspace = QWorkspace.workspace;
        QUserFavoritePosting qUserFavoritePosting = QUserFavoritePosting.userFavoritePosting;

        List<Posting> postings = queryFactory
            .selectFrom(qPosting)
            .leftJoin(qPosting.workspace, qWorkspace).fetchJoin()
            .leftJoin(qWorkspace.businessType, QBusinessType.businessType).fetchJoin()
            .leftJoin(qPosting.schedules, qPostingSchedule).fetchJoin()
            .leftJoin(qPostingSchedule.workingDays).fetchJoin()
            .where(
                qPosting.status.eq(PostingStatus.OPEN),
                qWorkspace.id.eq(workspaceId)
            )
            .orderBy(qPosting.createdAt.desc(), qPosting.id.desc())
            .fetch();

        if (ObjectUtils.isEmpty(postings)) {
            return Collections.emptyList();
        }

        List<Long> postingIds = postings.stream()
            .map(Posting::getId)
            .toList();

        Set<Long> scrappedPostingIds = new HashSet<>(
            queryFactory.select(qUserFavoritePosting.posting.id)
                .from(qUserFavoritePosting)
                .where(
                    qUserFavoritePosting.user.eq(user),
                    qUserFavoritePosting.posting.id.in(postingIds)
                )
                .fetch()
        );

        return postings.stream()
            .map(posting -> PostingListResponse.of(
                posting,
                scrappedPostingIds.contains(posting.getId())
            ))
            .toList();
    }

    @Override
    public PostingDetailResponse getPostingDetail(Long postingId, User user) {
        QPosting qPosting = QPosting.posting;
        QPostingSchedule qPostingSchedule = QPostingSchedule.postingSchedule;
        QWorkspace qWorkspace = QWorkspace.workspace;
        QUserFavoritePosting qUserFavoritePosting = QUserFavoritePosting.userFavoritePosting;

        Posting posting = queryFactory
            .selectFrom(qPosting)
            .leftJoin(qPosting.schedules, qPostingSchedule).fetchJoin()
            .leftJoin(qPostingSchedule.workingDays).fetchJoin()
            .leftJoin(qPosting.workspace, qWorkspace).fetchJoin()
            .leftJoin(qWorkspace.businessType, QBusinessType.businessType).fetchJoin()
            .where(
                qPosting.id.eq(postingId),
                qPosting.status.eq(PostingStatus.OPEN)
            )
            .fetchOne();

        if (ObjectUtils.isEmpty(posting)) {
            return null;
        }

        boolean scrapped = ObjectUtils.isNotEmpty(
            queryFactory
                .selectOne()
                .from(qUserFavoritePosting)
                .where(
                    qUserFavoritePosting.user.eq(user),
                    qUserFavoritePosting.posting.id.eq(postingId)
                )
                .fetchFirst()
        );

        return PostingDetailResponse.of(posting, scrapped);
    }

    @Override
    public Optional<Posting> findById(Long postingId) {
        QPosting qPosting = QPosting.posting;

        Posting posting = queryFactory
            .select(qPosting)
            .from(qPosting)
            .where(
                qPosting.id.eq(postingId),
                qPosting.status.eq(PostingStatus.OPEN)
            )
            .fetchOne();

        return ObjectUtils.isEmpty(posting) ? Optional.empty() : Optional.of(posting);
    }

    @Override
    public Optional<Posting> findByIdWithPessimisticLock(Long postingId) {
        QPosting qPosting = QPosting.posting;

        // SET LOCAL 은 현재 트랜잭션에만 적용되고 커밋/롤백 시 자동 복원된다
        entityManager.createNativeQuery(LOCK_TIMEOUT_STATEMENT).executeUpdate();

        // PESSIMISTIC_WRITE 는 outer join 의 nullable side 에 적용할 수 없으므로 fetch join 을 쓰지 않는다.
        // workspace 체인은 동일 트랜잭션 내 지연 로딩으로 접근한다.
        Posting posting = queryFactory
            .selectFrom(qPosting)
            .where(qPosting.id.eq(postingId))
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .fetchOne();

        return ObjectUtils.isEmpty(posting) ? Optional.empty() : Optional.of(posting);
    }

    @Override
    public long getManagerPostingCount(ManagerUser managerUser, ManagerPostingListFilterDto filter) {
        QPosting qPosting = QPosting.posting;
        QWorkspace qWorkspace = QWorkspace.workspace;

        Long count = queryFactory
            .select(qPosting.count())
            .from(qPosting)
            .join(qPosting.workspace, qWorkspace)
            .where(
                qWorkspace.managerUser.eq(managerUser),
                eqWorkspaceId(qWorkspace, filter.getWorkspaceId()),
                inPostingStatusOrDefault(qPosting, filter.getStatus())
            )
            .fetchOne();

        return ObjectUtils.isEmpty(count) ? 0 : count;
    }

    @Override
    public List<ManagerPostingListResponse> getManagerPostingsWithCursor(
        CursorPageRequest<CursorDto> request,
        ManagerUser managerUser,
        ManagerPostingListFilterDto filter
    ) {
        QPosting qPosting = QPosting.posting;
        QPostingSchedule qPostingSchedule = QPostingSchedule.postingSchedule;
        QWorkspace qWorkspace = QWorkspace.workspace;

        List<Long> postingIds = queryFactory
            .select(qPosting.id)
            .from(qPosting)
            .join(qPosting.workspace, qWorkspace)
            .where(
                qWorkspace.managerUser.eq(managerUser),
                eqWorkspaceId(qWorkspace, filter.getWorkspaceId()),
                inPostingStatusOrDefault(qPosting, filter.getStatus()),
                cursorConditions(qPosting, request.cursor(), false)
            )
            .orderBy(qPosting.createdAt.desc(), qPosting.id.desc())
            .limit(request.pageSize())
            .fetch();

        if (ObjectUtils.isEmpty(postingIds)) {
            return Collections.emptyList();
        }

        List<Posting> postings = queryFactory
            .selectFrom(qPosting)
            .leftJoin(qPosting.schedules, qPostingSchedule).fetchJoin()
            .leftJoin(qPostingSchedule.workingDays).fetchJoin()
            .leftJoin(qPosting.workspace, qWorkspace).fetchJoin()
            .leftJoin(qWorkspace.businessType, QBusinessType.businessType).fetchJoin()
            .where(qPosting.id.in(postingIds))
            .orderBy(qPosting.createdAt.desc(), qPosting.id.desc())
            .distinct()
            .fetch();

        return postings.stream()
            .map(ManagerPostingListResponse::of)
            .toList();
    }

    private BooleanExpression cursorConditions(QPosting qPosting, CursorDto cursor, Boolean payAmountSort) {
        if (ObjectUtils.isEmpty(cursor)) {
            return null;
        }
        
        // 급여순 정렬인 경우 급여와 ID 조건을 모두 적용
        if (BooleanUtils.isTrue(payAmountSort)) {
            return ltPayAmountAndId(qPosting, cursor);
        } else {
            // 최신순 정렬인 경우 생성일시와 ID 조건을 모두 적용
            return ltCreatedAtAndId(qPosting, cursor);
        }
    }

    private BooleanExpression ltCreatedAtAndId(QPosting qPosting, CursorDto cursor) {
        BooleanExpression createdAtCondition = cursor.getCreatedAt() != null 
            ? qPosting.createdAt.lt(cursor.getCreatedAt()) 
            : null;
        BooleanExpression idCondition = cursor.getId() != null 
            ? qPosting.id.lt(cursor.getId()) 
            : null;
        
        // 생성일시가 같을 때만 ID로 비교
        BooleanExpression createdAtEqualCondition = cursor.getCreatedAt() != null 
            ? qPosting.createdAt.eq(cursor.getCreatedAt()).and(qPosting.id.lt(cursor.getId()))
            : null;
        
        if (createdAtCondition != null && idCondition != null) {
            return createdAtCondition.or(createdAtEqualCondition);
        } else if (createdAtCondition != null) {
            return createdAtCondition;
        } else if (idCondition != null) {
            return idCondition;
        }
        return null;
    }

    private BooleanExpression ltPayAmountAndId(QPosting qPosting, CursorDto cursor) {
        if (cursor.getId() == null) {
            return null;
        }
        
        // 마지막 조회된 공고의 급여 정보를 조회
        Integer lastPayAmount = queryFactory
            .select(qPosting.payAmount)
            .from(qPosting)
            .where(qPosting.id.eq(cursor.getId()))
            .fetchOne();
        
        if (lastPayAmount == null) {
            // 해당 ID의 공고가 없으면 ID만으로 비교
            return qPosting.id.lt(cursor.getId());
        }
        
        // 급여가 다른 경우: payAmount < lastPayAmount
        BooleanExpression payAmountCondition = qPosting.payAmount.lt(lastPayAmount);
        
        // 급여가 같은 경우: payAmount = lastPayAmount AND id < cursor.id
        BooleanExpression payAmountEqualCondition = qPosting.payAmount.eq(lastPayAmount)
            .and(qPosting.id.lt(cursor.getId()));
        
        return payAmountCondition.or(payAmountEqualCondition);
    }

    private BooleanExpression eqWorkspaceId(QWorkspace qWorkspace, Long workspaceId) {
        return workspaceId != null ? qWorkspace.id.eq(workspaceId) : null;
    }

    private BooleanExpression inPostingStatusOrDefault(QPosting qPosting, Set<PostingStatus> statuses) {
        // DELETED 상태는 항상 제외
        BooleanExpression notDeleted = qPosting.status.ne(PostingStatus.DELETED);

        return ObjectUtils.isNotEmpty(statuses) ? notDeleted.and(qPosting.status.in(statuses)) : notDeleted;
    }

    private BooleanExpression eqProvince(QWorkspace qWorkspace, String province) {
        return province != null ? qWorkspace.province.eq(province) : null;
    }

    private BooleanExpression eqDistrict(QWorkspace qWorkspace, String district) {
        return district != null ? qWorkspace.district.eq(district) : null;
    }

    private BooleanExpression eqTown(QWorkspace qWorkspace, String town) {
        if (town == null) {
            return null;
        }
        // 필터는 행정동(역삼1동)인데 업장에는 법정동(역삼동)이 저장된 경우도 함께 찾는다
        String legalDong = RegionNameUtil.toLegalDongName(town);
        return legalDong.equals(town) ? qWorkspace.town.eq(town) : qWorkspace.town.in(town, legalDong);
    }

    private BooleanExpression businessTypeIn(QWorkspace qWorkspace, List<Long> businessTypeIds) {
        return ObjectUtils.isNotEmpty(businessTypeIds) ? qWorkspace.businessType.id.in(businessTypeIds) : null;
    }

    private BooleanExpression gtePayAmount(QPosting qPosting, Integer minPayAmount) {
        return minPayAmount != null ? qPosting.payAmount.goe(minPayAmount) : null;
    }

    private BooleanExpression ltePayAmount(QPosting qPosting, Integer maxPayAmount) {
        return maxPayAmount != null ? qPosting.payAmount.loe(maxPayAmount) : null;
    }

    /**
     * 근무 일정이 필터 시간대 안에 모두 들어가는지 본다. 종료가 시작보다 이른 일정은 다음 날 종료다.
     * 필터도 시작이 종료보다 늦으면 다음 날로 넘어가는 야간 시간대로 본다.
     * 한쪽만 보내면 시작은 "이후 시작", 종료는 "이전 종료"로 시각만 비교한다.
     */
    private BooleanExpression scheduleTimeWithin(QPostingSchedule schedule, java.time.LocalTime startTime, java.time.LocalTime endTime) {
        if (startTime == null) {
            return lteEndTime(schedule, endTime);
        }
        if (endTime == null) {
            return gteStartTime(schedule, startTime);
        }

        BooleanExpression sameDaySchedule = schedule.startTime.lt(schedule.endTime);
        BooleanExpression startsInWindow = schedule.startTime.goe(startTime);
        BooleanExpression endsInWindow = schedule.endTime.loe(endTime);

        if (startTime.isBefore(endTime)) {
            return sameDaySchedule.and(startsInWindow).and(endsInWindow);
        }

        BooleanExpression overnightScheduleInWindow = sameDaySchedule.not().and(startsInWindow).and(endsInWindow);
        BooleanExpression sameDayScheduleInWindow = sameDaySchedule.and(startsInWindow.or(endsInWindow));
        return overnightScheduleInWindow.or(sameDayScheduleInWindow);
    }

    private BooleanExpression gteStartTime(QPostingSchedule qPostingSchedule, java.time.LocalTime startTime) {
        return startTime != null ? qPostingSchedule.startTime.goe(startTime) : null;
    }

    private BooleanExpression workingDaysIn(QPostingSchedule schedule, List<java.time.DayOfWeek> workingDays) {
        return ObjectUtils.isNotEmpty(workingDays) ? schedule.workingDays.any().in(workingDays) : null;
    }

    private BooleanExpression lteEndTime(QPostingSchedule qPostingSchedule, java.time.LocalTime endTime) {
        return endTime != null ? qPostingSchedule.endTime.loe(endTime) : null;
    }

    private BooleanExpression withinBounds(QWorkspace qWorkspace, CoordinateDto coordinate1, CoordinateDto coordinate2) {
        BigDecimal minLat = coordinate1.getLatitude().min(coordinate2.getLatitude());
        BigDecimal maxLat = coordinate1.getLatitude().max(coordinate2.getLatitude());
        BigDecimal minLng = coordinate1.getLongitude().min(coordinate2.getLongitude());
        BigDecimal maxLng = coordinate1.getLongitude().max(coordinate2.getLongitude());
        
        return qWorkspace.latitude.between(minLat, maxLat)
            .and(qWorkspace.longitude.between(minLng, maxLng));
    }

    private BooleanExpression containsSearchKeyword(QPosting qPosting, QWorkspace qWorkspace, String searchKeyword) {
        String keyword = StringUtils.stripToNull(searchKeyword);
        if (keyword == null) {
            return null;
        }
        return qPosting.title.containsIgnoreCase(keyword)
            .or(qWorkspace.businessName.containsIgnoreCase(keyword));
    }

    private OrderSpecifier<?>[] getOrderSpecifiersForMapList(QPosting qPosting, PostingSortType sortType) {
        List<OrderSpecifier<?>> orderSpecifiers = new ArrayList<>();
        
        switch (sortType) {
            case PAY_AMOUNT:
                orderSpecifiers.add(qPosting.payAmount.desc());
                orderSpecifiers.add(qPosting.id.desc());
                break;
            case LATEST:
                orderSpecifiers.add(qPosting.createdAt.desc());
                orderSpecifiers.add(qPosting.id.desc());
                break;
        }
        
        return orderSpecifiers.toArray(new OrderSpecifier[0]);
    }

    private BooleanExpression cursorConditionsForMapList(QPosting qPosting, CursorDto cursor, PostingSortType sortType) {
        if (ObjectUtils.isEmpty(cursor)) {
            return null;
        }

        return switch (sortType) {
            case PAY_AMOUNT -> ltPayAmountAndId(qPosting, cursor);
            case LATEST -> ltCreatedAtAndId(qPosting, cursor);
        };
    }

    private OrderSpecifier<?>[] getOrderSpecifiers(QPosting qPosting, Boolean payAmountSort) {
        List<OrderSpecifier<?>> orderSpecifiers = new java.util.ArrayList<>();
        
        // 급여순이 true인 경우 급여를 첫 번째 정렬 기준으로 설정
        if (BooleanUtils.isTrue(payAmountSort)) {
            orderSpecifiers.add(qPosting.payAmount.desc());
            // 급여가 같은 경우 ID로 정렬
            orderSpecifiers.add(qPosting.id.desc());
        } else {
            // 기본적으로 최신순 정렬 적용
            orderSpecifiers.add(qPosting.createdAt.desc());
            // 마지막에 ID로 정렬하여 일관성 보장
            orderSpecifiers.add(qPosting.id.desc());
        }
        
        return orderSpecifiers.toArray(new OrderSpecifier[0]);
    }


    @Override
    public Optional<ManagerPostingDetailResponse> getManagerPostingDetail(Long postingId, ManagerUser managerUser) {
        QPosting qPosting = QPosting.posting;
        QPostingSchedule qPostingSchedule = QPostingSchedule.postingSchedule;
        QWorkspace qWorkspace = QWorkspace.workspace;

        Posting posting = queryFactory
            .selectFrom(qPosting)
            .leftJoin(qPosting.schedules, qPostingSchedule).fetchJoin()
            .leftJoin(qPostingSchedule.workingDays).fetchJoin()
            .leftJoin(qPosting.workspace, qWorkspace).fetchJoin()
            .leftJoin(qWorkspace.businessType, QBusinessType.businessType).fetchJoin()
            .where(
                qPosting.id.eq(postingId),
                qWorkspace.managerUser.eq(managerUser),
                qPosting.status.ne(PostingStatus.DELETED)
            )
            .fetchOne();

        if (ObjectUtils.isEmpty(posting)) {
            return Optional.empty();
        }

        return Optional.of(ManagerPostingDetailResponse.of(posting));
    }

    @Override
    public Optional<Posting> findByManagerAndId(Long postingId, ManagerUser managerUser) {
        QPosting qPosting = QPosting.posting;
        QWorkspace qWorkspace = QWorkspace.workspace;

        Posting posting = queryFactory
            .selectFrom(qPosting)
            .join(qPosting.workspace, qWorkspace)
            .where(
                qPosting.id.eq(postingId),
                qWorkspace.managerUser.eq(managerUser)
            )
            .fetchOne();

        return ObjectUtils.isEmpty(posting) ? Optional.empty() : Optional.of(posting);
    }


    @Override
    public PostingFilterOptionsResponse getPostingFilterOptions() {
        QWorkspace qWorkspace = QWorkspace.workspace;
        QPosting qPosting = QPosting.posting;

        List<String> provinces = queryFactory
            .select(qWorkspace.province)
            .from(qPosting)
            .join(qPosting.workspace, qWorkspace)
            .where(qPosting.status.eq(PostingStatus.OPEN))
            .groupBy(qWorkspace.province)
            .orderBy(qWorkspace.province.asc())
            .fetch();

        List<String> districts = queryFactory
            .select(qWorkspace.district)
            .from(qPosting)
            .join(qPosting.workspace, qWorkspace)
            .where(qPosting.status.eq(PostingStatus.OPEN))
            .groupBy(qWorkspace.district)
            .orderBy(qWorkspace.district.asc())
            .fetch();

        List<String> towns = queryFactory
            .select(qWorkspace.town)
            .from(qPosting)
            .join(qPosting.workspace, qWorkspace)
            .where(qPosting.status.eq(PostingStatus.OPEN))
            .groupBy(qWorkspace.town)
            .orderBy(qWorkspace.town.asc())
            .fetch();

        return PostingFilterOptionsResponse.of(provinces, districts, towns);
    }



}
