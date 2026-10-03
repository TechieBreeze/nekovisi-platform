package com.contesthelper.repository;

import com.contesthelper.model.Registration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public interface RegistrationRepository extends JpaRepository<Registration, Long> {
    List<Registration> findByFormIdOrderByIdAsc(Long formId);
    List<Registration> findByFormIdAndSourceOrderByIdAsc(Long formId, String source);
    long countByFormId(Long formId);

    /**
     * R11-B-04 修复：批量按 ID 加载报名（IN 查询）。
     *
     * <p>替代 {@code findAllById(idCollection)}：同样行为但语义化为「用于解决
     * ContestPushService.computeExpectedTeams / showXxx 内的 N+1」，
     * 现有 findAllById 仍保留作为通用入口。
     */
    @org.springframework.data.jpa.repository.Query(
        "SELECT r FROM Registration r WHERE r.id IN :ids")
    java.util.List<Registration> findAllByIds(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);
    /**
     * 批量取每个 form_id 的报名数（IN 查询）— 避免 listContests N+1
     * 返回 Map<formId, count>
     */
    @org.springframework.data.jpa.repository.Query(
        "SELECT r.formId, COUNT(r) FROM Registration r WHERE r.formId IN :formIds GROUP BY r.formId")
    java.util.List<Object[]> countByFormIdInRaw(@org.springframework.data.repository.query.Param("formIds") java.util.Collection<Long> formIds);

    default java.util.Map<Long, Long> countByFormIdIn(java.util.Collection<Long> formIds) {
        java.util.Map<Long, Long> map = new java.util.HashMap<>();
        for (Object[] row : countByFormIdInRaw(formIds)) {
            map.put((Long) row[0], (Long) row[1]);
        }
        return map;
    }
    Optional<Registration> findByFormIdAndId(Long formId, Long id);

    @Query("SELECT DISTINCT r.source FROM Registration r WHERE r.formId = :formId AND r.source <> ''")
    List<String> findDistinctNonEmptySourceByFormId(@Param("formId") Long formId);

    @Query("SELECT r.source, COUNT(r.id) FROM Registration r " +
           "WHERE r.formId = :formId AND r.source <> '' GROUP BY r.source")
    List<Object[]> sourceCountRows(@Param("formId") Long formId);

    default Map<String, Object> countBySource(Long formId) {
        Map<String, Object> m = new HashMap<>();
        for (Object[] row : sourceCountRows(formId)) {
            m.put(String.valueOf(row[0]), row[1]);
        }
        return m;
    }

    @Query("SELECT r.id FROM Registration r WHERE r.formId = :formId AND r.source = :source")
    List<Long> findIdsByFormIdAndSource(@Param("formId") Long formId, @Param("source") String source);

    @Query("SELECT r.id FROM Registration r WHERE r.formId = :formId AND r.source IN :sources")
    List<Long> findIdsByFormIdAndSourceIn(@Param("formId") Long formId, @Param("sources") List<String> sources);

    @Modifying
    @Transactional
    void deleteByFormId(Long formId);

    @Modifying
    @Transactional
    int deleteByFormIdAndSource(Long formId, String source);

    @Modifying
    @Transactional
    int deleteByFormIdAndIdIn(Long formId, List<Long> ids);
}
