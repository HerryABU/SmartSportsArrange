package com.sports.repository.clazz;

import com.sports.entity.clazz.ClassInfo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ClassInfoRepository extends JpaRepository<ClassInfo, Long>, JpaSpecificationExecutor<ClassInfo> {

    Optional<ClassInfo> findByName(String name);

    Optional<ClassInfo> findByGradeAndName(String grade, String name);

    Optional<ClassInfo> findByCode(String code);

    List<ClassInfo> findByGrade(String grade);

    List<ClassInfo> findByTeacherUserId(Long teacherUserId);

    List<ClassInfo> findByIsParticipatingTrue();

    boolean existsByName(String name);

    boolean existsByCode(String code);

    /** 绕过类级 @SQLRestriction 取全部行（含软删），用于重建时判定可否复用软删行。 */
    @Query(value = "SELECT * FROM class_info", nativeQuery = true)
    List<ClassInfo> findAllIncludingDeleted();

    /** 恢复软删班级：findById 被 @SQLRestriction 挡住，必须原生 UPDATE。 */
    @Modifying
    @Query(value = "UPDATE class_info SET deleted_at = NULL WHERE id = :id", nativeQuery = true)
    int restore(@Param("id") Long id);


    /** 届隔离：按届过滤 */
    List<ClassInfo> findByMeetId(Long meetId);

    /** 届隔离：本届查重（复合唯一键含 meet_id，跨届同名合法） */
    boolean existsByMeetIdAndName(Long meetId, String name);

    boolean existsByMeetIdAndCode(Long meetId, String code);

    /** 届隔离：本届含软删行（绕过 @SQLRestriction），用于重建时复用软删行 */
    @Query(value = "SELECT * FROM class_info WHERE meet_id = :meetId", nativeQuery = true)
    List<ClassInfo> findAllIncludingDeletedByMeetId(@Param("meetId") Long meetId);
}
