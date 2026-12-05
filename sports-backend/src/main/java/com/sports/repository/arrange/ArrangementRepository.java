package com.sports.repository.arrange;

import com.sports.entity.arrange.Arrangement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface ArrangementRepository extends JpaRepository<Arrangement, Long>, JpaSpecificationExecutor<Arrangement> {

    List<Arrangement> findByEventId(Long eventId);

    /**
     * 同一 事件×运动员 可能同时存在 预赛(preliminary) 与 决赛(final) 两条编排（二次编排后），
     * 单条 Optional 语义会触发 NonUniqueResultException。
     * 取数规则：优先决赛轮；无决赛时取最新一条（id 最大）。
     */
    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND a.athlete.id = :athleteId ORDER BY CASE WHEN COALESCE(a.round, 'final') = 'final' THEN 0 ELSE 1 END ASC, a.id DESC")
    List<Arrangement> findByEventIdAndAthleteIdAllRounds(@Param("eventId") Long eventId, @Param("athleteId") Long athleteId);

    default Optional<Arrangement> findByEventIdAndAthleteId(Long eventId, Long athleteId) {
        List<Arrangement> rows = findByEventIdAndAthleteIdAllRounds(eventId, athleteId);
        if (rows.isEmpty()) return Optional.empty();
        // 优先决赛轮（round 为 null 视作 final，历史 NULL 行兼容），取该轮 id 最大的一条；否则取全轮 id 最大
        return rows.stream()
                .filter(a -> "final".equals(a.getRound() == null ? "final" : a.getRound()))
                .max(java.util.Comparator.comparing(Arrangement::getId))
                .or(() -> rows.stream().max(java.util.Comparator.comparing(Arrangement::getId)));
    }

    /** 按赛次查询编排（历史 NULL 行视作 final） */
    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round ORDER BY a.heat ASC, a.lane ASC")
    List<Arrangement> findByEventIdAndRoundOrderByHeatAscLaneAsc(@Param("eventId") Long eventId, @Param("round") String round);

    /** 全部赛次编排（兼容历史调用/导出） */
    List<Arrangement> findByEventIdOrderByHeatAscLaneAsc(Long eventId);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round")
    List<Arrangement> findByEventIdAndRound(@Param("eventId") Long eventId, @Param("round") String round);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round AND a.grade = :grade AND a.gender = :gender")
    List<Arrangement> findByEventRoundGradeGender(@Param("eventId") Long eventId,
                                                  @Param("round") String round,
                                                  @Param("grade") String grade,
                                                  @Param("gender") String gender);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round AND a.heat = :heat")
    List<Arrangement> findByEventRoundHeat(@Param("eventId") Long eventId,
                                           @Param("round") String round,
                                           @Param("heat") Integer heat);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round AND a.athlete.id = :athleteId")
    Optional<Arrangement> findByEventRoundAthleteId(@Param("eventId") Long eventId,
                                                    @Param("round") String round,
                                                    @Param("athleteId") Long athleteId);

    @Modifying
    @Query("DELETE FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round")
    void deleteByEventIdAndRound(@Param("eventId") Long eventId, @Param("round") String round);

    @Modifying
    @Query("DELETE FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round AND a.grade = :grade AND a.gender = :gender")
    void deleteByEventRoundGradeGender(@Param("eventId") Long eventId, @Param("round") String round,
                                       @Param("grade") String grade, @Param("gender") String gender);

    /**
     * U12/B18：仅删除「非人工锁定」行——自动重排时保留 isManual=true 的人工调整项，避免覆盖。
     */
    /**
     * U12/B18：只取「人工锁定」行。
     *
     * <p><b>必须在 SQL 层过滤，不能先查出整轮再在 Java 里 filter。</b>
     * 原因：紧随其后会执行 {@link #deleteNonManualByEventRoundGradeGender} 这样的
     * bulk JPQL DELETE，bulk delete 绕过持久化上下文——被删掉的行仍以托管实体形式留在
     * 当前 session 里。SQLite 的 {@code id integer} 主键在删除最大 id 后会复用该 id，
     * 新插入行拿到同一个 id 时就会撞上 session 里那个「已删除但仍在托管」的实例，
     * 抛 Hibernate 的
     * 「A different object with the same identifier value was already associated with the session」。
     * 只查锁定行即可完全不触碰待删行，从根上避免该冲突。</p>
     */
    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round "
            + "AND a.grade = :grade AND a.gender = :gender AND a.isManual = true "
            + "ORDER BY a.heat ASC, a.lane ASC")
    List<Arrangement> findManualByEventRoundGradeGender(@Param("eventId") Long eventId,
                                                       @Param("round") String round,
                                                       @Param("grade") String grade,
                                                       @Param("gender") String gender);

    @Modifying
    @Query("DELETE FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round "
            + "AND a.grade = :grade AND a.gender = :gender AND (a.isManual = false OR a.isManual IS NULL)")
    void deleteNonManualByEventRoundGradeGender(@Param("eventId") Long eventId, @Param("round") String round,
                                                @Param("grade") String grade, @Param("gender") String gender);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND COALESCE(a.round, 'final') = :round AND a.qualified = true ORDER BY a.prelimRank ASC")
    List<Arrangement> findQualifiedByEventIdAndRound(@Param("eventId") Long eventId, @Param("round") String round);

    @Query("SELECT COUNT(a) FROM Arrangement a WHERE a.event.id = :eventId AND a.round = 'preliminary'")
    long countPreliminaryByEventId(@Param("eventId") Long eventId);

    @Query("SELECT MAX(a.version) FROM Arrangement a WHERE a.event.id = :eventId")
    Integer findMaxVersionByEventId(@Param("eventId") Long eventId);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND a.version = :version")
    List<Arrangement> findByEventIdAndVersion(@Param("eventId") Long eventId, @Param("version") Integer version);

    @Modifying
    @Query("DELETE FROM Arrangement a WHERE a.event.id = :eventId")
    void deleteByEventId(@Param("eventId") Long eventId);

    /** 兼项冲突消解：取消某运动员某项目时，同步移出该运动员该项目全部轮次的编排 */
    @Modifying
    @Query("DELETE FROM Arrangement a WHERE a.athlete.id = :athleteId AND a.event.id = :eventId")
    void deleteByAthleteIdAndEventId(@Param("athleteId") Long athleteId, @Param("eventId") Long eventId);

    @Modifying
    @Query("DELETE FROM Arrangement a WHERE a.event.id = :eventId AND a.version = :version")
    void deleteByEventIdAndVersion(@Param("eventId") Long eventId, @Param("version") Integer version);

    @Query("SELECT COUNT(a) FROM Arrangement a WHERE a.event.id = :eventId")
    long countByEventId(@Param("eventId") Long eventId);

    @Query("SELECT COUNT(DISTINCT a.event.id) FROM Arrangement a")
    long findDistinctEventCount();

    /** 当前届报名涉及的项目中，已有编排的项目 id（待办统计按届口径） */
    @Query("SELECT DISTINCT a.event.id FROM Arrangement a WHERE a.event.id IN :eventIds")
    Set<Long> findDistinctEventIds(@Param("eventIds") Collection<Long> eventIds);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id = :eventId AND a.athlete.classInfo.id = :classId")
    List<Arrangement> findByEventIdAndClassId(@Param("eventId") Long eventId, @Param("classId") Long classId);

    @Query("SELECT a FROM Arrangement a WHERE a.event.id IN :eventIds AND a.athlete.id = :athleteId")
    List<Arrangement> findByEventIdsAndAthleteId(@Param("eventIds") List<Long> eventIds, @Param("athleteId") Long athleteId);

    @Query("SELECT a FROM Arrangement a WHERE a.athlete.classInfo.id = :classId")
    List<Arrangement> findByClassId(@Param("classId") Long classId);

    /** 按运动员 id 集合返回「被编排引用」的运动员 id 集合（批量删除约束校验用） */
    @Query("SELECT DISTINCT a.athlete.id FROM Arrangement a WHERE a.athlete.id IN :ids")
    List<Long> findAthleteIdsIn(@Param("ids") List<Long> ids);


    /** 届隔离：按届过滤 */
    List<Arrangement> findByMeetId(Long meetId);
}
