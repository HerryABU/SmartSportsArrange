package com.sports.repository.orderbook;

import com.sports.entity.orderbook.OrderBookEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** 秩序册细则（内容条目）仓储。软删除同 {@link OrderBookSectionRepository}。 */
public interface OrderBookEntryRepository extends JpaRepository<OrderBookEntry, Long> {

    /** 某个目录下的全部细则，按排序取（含未启用的，设计器要能编辑）。 */
    @Query("SELECT e FROM OrderBookEntry e WHERE e.section.id = :sectionId ORDER BY e.sortOrder, e.id")
    List<OrderBookEntry> findBySection(@Param("sectionId") Long sectionId);

    /** 某一届的全部细则（联表目录），用于整体预览与导出。 */
    @Query("SELECT e FROM OrderBookEntry e JOIN e.section s WHERE s.meet.id = :meetId ORDER BY s.sortOrder, e.sortOrder, e.id")
    List<OrderBookEntry> findByMeet(@Param("meetId") Long meetId);

    /** 某一届下指定数据源的系统细则（保证一个板块只铺一次）。 */
    @Query("SELECT e FROM OrderBookEntry e JOIN e.section s "
            + "WHERE s.meet.id = :meetId AND e.sourceKey = :sourceKey")
    List<OrderBookEntry> findBySource(@Param("meetId") Long meetId, @Param("sourceKey") String sourceKey);

    /** 同 {@link OrderBookSectionRepository#countByMeet}：走显式 {@code e.section.id} 避免实体/Long 比较。 */
    @Query("SELECT COUNT(e) FROM OrderBookEntry e WHERE e.section.id = :sectionId")
    long countBySection(@Param("sectionId") Long sectionId);

    /** 同目录最大排序值 +1。 */
    @Query("SELECT COALESCE(MAX(e.sortOrder), 0) FROM OrderBookEntry e WHERE e.section.id = :sectionId")
    int maxSortOrder(@Param("sectionId") Long sectionId);

    /** 某个目录下的全部细则（未软删的），供目录删除时整目录收口。 */
    @Query("SELECT e FROM OrderBookEntry e WHERE e.section.id = :sectionId")
    List<OrderBookEntry> findBySectionId(@Param("sectionId") Long sectionId);

    /**
     * 恢复（原生 SQL）。
     *
     * <p>类级 {@code @SQLRestriction} 不只过滤 JPQL，Hibernate 6 的 {@code EntityManager.find}
     * 同样受它约束——于是已软删的行 {@code findById} 直接查不到，{@code restore} 必然抛
     * 「细则不存在」。原生 SQL 不经过 restriction 求值，是这里唯一能落地恢复的写法。
     */
    @Modifying
    @Query(value = "UPDATE order_book_entry SET deleted_at = NULL WHERE id = :id", nativeQuery = true)
    int restore(@Param("id") Long id);


    /** 届隔离：按届过滤 */
    List<OrderBookEntry> findByMeetId(Long meetId);
}
