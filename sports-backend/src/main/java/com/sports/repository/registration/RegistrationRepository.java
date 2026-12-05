package com.sports.repository.registration;

import com.sports.entity.registration.Registration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface RegistrationRepository extends JpaRepository<Registration, Long>, JpaSpecificationExecutor<Registration> {

    Optional<Registration> findByAthleteIdAndEventId(Long athleteId, Long eventId);

    List<Registration> findByEventId(Long eventId);

    List<Registration> findByAthleteId(Long athleteId);

    List<Registration> findByStatus(String status);

    List<Registration> findByEventIdAndStatus(Long eventId, String status);

    @Query("SELECT r FROM Registration r WHERE r.athlete.id = :athleteId")
    List<Registration> findAllByAthleteId(@Param("athleteId") Long athleteId);

    @Query("SELECT COUNT(r) FROM Registration r WHERE r.event.id = :eventId AND r.status = 'approved'")
    long countApprovedByEventId(@Param("eventId") Long eventId);

    /**
     * 各项目的「已审核报名」人数 —— 一次分组查询取回，供项目列表回填
     * （前端「百分比 ↔ 人数」双向折算要选基数：最大报名人数 or 实际报名人数）。
     *
     * <p>刻意用分组而不是逐项目 countApprovedByEventId：后者是 N 次查询，列表一页就有几十个项目。
     * 返回 {@code Object[]{eventId, count}}。</p>
     */
    @Query("SELECT r.event.id, COUNT(r) FROM Registration r WHERE r.status = 'approved' GROUP BY r.event.id")
    List<Object[]> countApprovedGroupByEvent();

    @Query("SELECT COUNT(r) FROM Registration r WHERE r.athlete.classInfo.id = :classId AND r.event.id = :eventId AND r.status = 'approved'")
    long countByClassAndEvent(@Param("classId") Long classId, @Param("eventId") Long eventId);

    @Query("SELECT r FROM Registration r WHERE r.event.id = :eventId AND r.status = 'approved'")
    List<Registration> findApprovedByEventId(@Param("eventId") Long eventId);

    /**
     * 一次取回多个项目的已审核报名（带 athlete 关联，避免逐条懒加载）。
     *
     * <p>供编排期按 (项目 × 年级) 展开单元时批量预取：旧实现对每个单元调用
     * {@link #findApprovedByEventId}，同一项目被「年级数」次重复查询，60 单元即 120+ 次。
     * 用 {@code join fetch} 一次把 athlete 带上，内存里再按年级分组。</p>
     */
    @Query("SELECT DISTINCT r FROM Registration r JOIN FETCH r.athlete "
            + "WHERE r.event.id IN :eventIds AND r.status = 'approved'")
    List<Registration> findApprovedByEventIds(@Param("eventIds") Collection<Long> eventIds);

    @Query("SELECT r FROM Registration r WHERE r.event.id = :eventId "
            + "AND (r.athlete.grade = :grade OR r.athlete.grade = :gradeShort) "
            + "AND r.athlete.gender = :gender AND r.status = 'approved'")
    List<Registration> findApprovedByEventGradeGender(@Param("eventId") Long eventId,
                                                       @Param("grade") String grade,
                                                       @Param("gradeShort") String gradeShort,
                                                       @Param("gender") String gender);

    boolean existsByAthleteIdAndEventId(Long athleteId, Long eventId);

    boolean existsByAthleteIdAndEventIdAndTeamTag(Long athleteId, Long eventId, String teamTag);

    @Query("SELECT r FROM Registration r WHERE r.athlete.id IN :athleteIds")
    List<Registration> findByAthleteIdIn(@Param("athleteIds") List<Long> athleteIds);

    @Query("SELECT r FROM Registration r WHERE r.athlete.id IN :athleteIds AND r.status != 'withdrawn'")
    List<Registration> findActiveByAthleteIdIn(@Param("athleteIds") List<Long> athleteIds);

    @Query("SELECT COUNT(r) FROM Registration r WHERE r.status = 'pending'")
    long countPending();

    @Query("SELECT r FROM Registration r WHERE r.event.id = :eventId AND r.athlete.classInfo.id = :classId")
    List<Registration> findByEventIdAndClassId(@Param("eventId") Long eventId, @Param("classId") Long classId);

    /** 某届下全部报名（含各状态） */
    List<Registration> findByMeetId(Long meetId);

    /** 尚未归属届的报名（历史回填用） */
    List<Registration> findByMeetIdIsNull();

    /** 已报名（approved）运动员去重 id 列表——供「仅显示已报名运动员」名单过滤 */
    @Query("SELECT DISTINCT r.athlete.id FROM Registration r WHERE r.status = 'approved'")
    List<Long> findDistinctApprovedAthleteIds();

    /** 届隔离：当前届已报名（approved）运动员去重 id */
    @Query("SELECT DISTINCT r.athlete.id FROM Registration r WHERE r.status = 'approved' AND r.meet.id = :meetId")
    List<Long> findDistinctApprovedAthleteIdsByMeetId(@Param("meetId") Long meetId);
}
