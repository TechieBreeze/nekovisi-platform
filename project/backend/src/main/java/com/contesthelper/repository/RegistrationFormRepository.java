package com.contesthelper.repository;

import com.contesthelper.model.RegistrationForm;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface RegistrationFormRepository extends JpaRepository<RegistrationForm, Long> {
    List<RegistrationForm> findAllByOrderByIdDesc();

    /**
     * 定向冻结：只写 frozen / frozen_at 两列。
     *
     * <p>不能用 {@code forms.save(form)}：RegistrationForm 无 @Version（且 frozen 列
     * 已标 {@code updatable=false}），save 走 merge 发的是全列 UPDATE。时序：
     * <pre>
     * A 调 PUT /forms/{id}，requireWritable 读到 frozen=false（未冻结，放行）
     * B 归档比赛 → 冻结这张表
     * A 继续执行 forms.save(A 的陈旧快照) → 全列 UPDATE 把 frozen 写回 false
     * </pre>
     * 结果：冻结被无声撤销，端点还返回 200。同类问题在 Contest 上已经用
     * {@link ContestRepository#updateOjIds} 修过一次（见该方法注释）。
     *
     * <p>配套要求：frozen / frozen_at 必须是 {@code updatable=false}，
     * 否则任何普通 save 都还能写它们，定向 UPDATE 就只是"另一条路"而非唯一路。
     *
     * <p><b>clearAutomatically = true</b>：定向 UPDATE 之后一级缓存里那份
     * RegistrationForm 实体仍然是冻结前的值，不清掉的话后续任何
     * {@code findById} 都会拿它当答案。现在所有判冻结的地方都走
     * {@link #findFrozenFlag} 标量投影（所以这不是当前 bug），但那是一条
     * **约定**：下一个人用 findById 读 frozen 就会拿到陈旧缓存。
     * 清掉持久化上下文让这个约定变成结构保证 —— 缓存里根本不存在陈旧副本。
     *
     * @return 受影响行数；0 表示表不存在或已冻结（调用方按幂等处理）
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update RegistrationForm f set f.frozen = true, f.frozenAt = :at where f.id = :id and f.frozen = false")
    int freezeIfNotFrozen(@Param("id") Long id, @Param("at") LocalDateTime at);

    /**
     * 定向解冻：只写 frozen / frozen_at 两列。同 {@link #freezeIfNotFrozen} 的理由。
     *
     * <p>clearAutomatically 的另一个理由：解冻之后调用方通常继续用之前加载的
     * 实体（deleteContest 里 {@code buildContestResponse(contest)}）。不清缓存
     * 的话那份实体还带着 frozen=true 的旧副本。
     *
     * @return 受影响行数；0 表示表不存在或本来就没冻结
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update RegistrationForm f set f.frozen = false, f.frozenAt = null where f.id = :id and f.frozen = true")
    int unfreezeIfFrozen(@Param("id") Long id);

    /**
     * 读 frozen 列的**数据库真值**（标量投影，不进一级缓存）。
     *
     * <p>为什么不能直接用 {@code findById(...).isFrozen()} 判冻结：定向 UPDATE
     * 不会同步 Hibernate 一级缓存。同一事务里先 freeze 再查实体，拿到的仍是
     * 缓存里的旧值 frozen=false → 守卫据此做出错误决定。
     * （实测：DeleteContestUnfreezeOrderTest 里的同名场景读出 false。）
     *
     * <p>标量投影每次都真查 DB，绕开缓存。
     */
    @Query("select f.frozen from RegistrationForm f where f.id = :id")
    Boolean findFrozenFlag(@Param("id") Long id);
}
