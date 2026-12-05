package com.sports.repository.event;

import com.sports.entity.event.Event;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface EventRepository extends JpaRepository<Event, Long>, JpaSpecificationExecutor<Event> {

    Optional<Event> findByCode(String code);

    List<Event> findByCategory(String category);

    List<Event> findByGenderLimit(String genderLimit);

    List<Event> findByIsEnabledTrue();

    List<Event> findByCategoryAndGenderLimit(String category, String genderLimit);

    List<Event> findByIsEnabledTrueOrderBySortOrderAsc();

    Optional<Event> findByNameAndIsEnabledTrue(String name);

    List<Event> findByIsEnabledTrueAndNameContaining(String name);

    boolean existsByCode(String code);

    /** 软删行仍占 code 唯一索引（@SQLRestriction 让 existsByCode 看不见），用原生 SQL 捞出以便重建时复用。 */
    @Query(value = "SELECT * FROM event WHERE code = :code AND deleted_at IS NOT NULL", nativeQuery = true)
    List<Event> findDeletedByCode(@Param("code") String code);

    /** 复用软删行的原 id 复活它，绕开类级 @SQLRestriction。 */
    @Modifying
    @Query(value = "UPDATE event SET deleted_at = NULL WHERE id = :id", nativeQuery = true)
    int restore(@Param("id") Long id);
}
