package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 报名表冻结守卫。
 *
 * <p>为什么要集中在一处：冻结后需要拒绝的写入口有 8 个（改表单、删表单、
 * 录报名、改报名、删报名、按来源删、改来源↔组别、CSV 导入）。如果在每个
 * controller 方法里各写一遍守卫，漏掉一个就是漏洞 —— 而且将来新增端点时
 * 很容易忘。所以统一走 {@link #requireWritable}。
 *
 * <p>规则：
 * <ul>
 *   <li>冻结表：任何写操作 → 400</li>
 *   <li>一表一比赛：一张表同时只能被一场比赛占用 → 400</li>
 * </ul>
 *
 * <p><b>占用状态集合 = {preparing, running, finished, archiving}</b>，只有 archived
 * 释放表。这份集合只在 {@link #OCCUPYING_STATUSES} 一处定义，建赛拦截、删表拦截、
 * 冻结守卫、解冻守卫四个方向全部复用它，避免判定口径漂移。
 */
@Service
public class RegistrationFormGuard {

    private static final Logger log = LoggerFactory.getLogger(RegistrationFormGuard.class);

    /**
     * <b>算占用</b>的状态集合：一张表被这些状态的任一比赛引用即视为被占用。
     *
     * <p>只有 archived 释放「占用」标记：即同一张表可以同时有一场 archived 比赛
     * 和一场新比赛引用（DB 层由 V9 的部分唯一索引
     * {@code WHERE form_id IS NOT NULL AND status <> 'archived'} 保证）。
     *
     * <p>但 archived 比赛**并没有放弃它的表**：归档时该表已被冻结
     * （{@link #freezeIfNotFrozen}），而冻结表不可用于新比赛
     * （{@link #assertNotUsedByOccupyingContest} 里的"冻结表不可复用"守卫）。
     * 所以「索引层面 released」与「业务层面仍独占」是两件不同的事，
     * 两者叠加的结果就是：归档比赛的表要复用，只能先删掉那场归档比赛（自动解冻）。
     *
     * <p>历史 bug：这里曾是 {@code List.of("finished", "archived")} 传给
     * {@code findByFormIdAndStatusNotIn}（即 finished **不**算占用）→ A(finished) 与
     * B(preparing) 共用一张表 → A 归档冻结时把 B 冻死。
     *
     * <p>占用集合只在这里定义一次，所有判定方向（建赛拦截、删表拦截、冻结守卫、
     * 解冻守卫）都复用它，避免两处漂移。V9 的部分唯一索引谓词必须与本集合一致，
     * 否则会出现「代码认为可复用、DB 拒绝」或反之（V8 就踩过这个坑）。
     */
    public static final List<String> OCCUPYING_STATUSES =
            List.of("preparing", "running", "finished", "archiving");

    private final RegistrationFormRepository forms;
    private final ContestRepository contests;

    public RegistrationFormGuard(RegistrationFormRepository forms, ContestRepository contests) {
        this.forms = forms;
        this.contests = contests;
    }

    /**
     * 取报名表，不存在则 404；已冻结则 400。
     *
     * <p>所有写入口第一步都调它。读入口不要调。
     */
    public RegistrationForm requireWritable(Long formId) {
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
        // 用 DB 真值判冻结，不用实体上的 isFrozen()：定向 UPDATE 不同步一级缓存，
        // 同事务/同 session 内先 freeze 再走本守卫时，实体里仍是旧的 false
        // → 冻结表会被放行写。
        if (Boolean.TRUE.equals(forms.findFrozenFlag(formId))) {
            throw ApiException.badRequest(
                    "报名表已随比赛归档冻结，不可编辑。如需修改请复制该表新建一张");
        }
        if (contests.findByFormId(formId).stream().anyMatch(c -> List.of("finished", "archiving", "archived").contains(c.getStatus()))) {
            throw ApiException.badRequest("比赛已结束或正在归档，报名数据只读");
        }
        return form;
    }

    public void assertDestructiveChangeAllowed(Long formId) {
        if (contests.findByFormId(formId).stream().anyMatch(c -> !"preparing".equals(c.getStatus()))) {
            throw ApiException.conflict("只有准备期可以替换或删除报名；赛中请使用追加选手或受控信息修正");
        }
    }

    /**
     * 冻结报名表（比赛归档时调用）。幂等：已冻结则不重复写 frozen_at。
     *
     * <p>走定向 UPDATE（{@code freezeIfNotFrozen}）而不是 {@code forms.save()}，
     * 理由见 {@link RegistrationFormRepository#freezeIfNotFrozen}。
     */
    @Transactional
    public void freeze(Long formId) {
        if (formId == null) {
            return;
        }
        RegistrationForm form = forms.findById(formId).orElse(null);
        if (form == null) {
            log.warn("[RegistrationForm] 冻结跳过：报名表不存在 formId={}", formId);
            return;
        }
        if (Boolean.TRUE.equals(forms.findFrozenFlag(formId))) {
            // 已冻结：幂等返回，不重复写 frozen_at
            return;
        }
        int updated = forms.freezeIfNotFrozen(formId, LocalDateTime.now());
        if (updated > 0) {
            log.info("[RegistrationForm] 冻结报名表 formId={} name={}", formId, form.getName());
        }
    }

    /**
     * 解冻报名表（比赛被删除 / 归档失败回滚时调用）。
     *
     * <p>只在**没有任何仍在占用的比赛**引用它时才解冻 —— 万一还有别的比赛在用，
     * 解冻会让仍在使用它的比赛突然可编辑，历史数据能被改。
     */
    @Transactional
    public void unfreezeIfUnreferenced(Long formId) {
        if (formId == null) {
            return;
        }
        // 读 DB 真值而不是 findById(...).isFrozen()：定向 UPDATE 不同步一级缓存，
        // 同事务内先 freeze 再读实体拿到的是旧值，会让本该拒解冻的场景误判为"没冻"。
        if (!Boolean.TRUE.equals(forms.findFrozenFlag(formId))) {
            return;
        }
        List<Contest> stillUsed = contests.findByFormIdAndStatusIn(
                formId, OCCUPYING_STATUSES);
        if (!stillUsed.isEmpty()) {
            log.warn("[RegistrationForm] 暂不解冻 formId={}，仍被 {} 场比赛引用: {}",
                    formId, stillUsed.size(),
                    stillUsed.stream().map(c -> c.getId() + "/" + c.getStatus()).toList());
            return;
        }
        int updated = forms.unfreezeIfFrozen(formId);
        if (updated > 0) {
            log.info("[RegistrationForm] 解冻报名表 formId={}", formId);
        }
    }

    /**
     * 无条件解冻（归档流程回滚用）。
     *
     * <p>与 {@link #unfreezeIfUnreferenced} 的区别：不解冻会导致 B1 那种
     * 「0 场归档比赛 + 1 场 finished 比赛 + frozen=true」的表永久锁死 ——
     * 这张表没有"还在占用它的比赛"，但被冻结守卫挡着，用户改不了、删不掉、
     * 也没有任何恢复入口。
     *
     * <p>为什么可以无条件：调用方是归档失败回滚路径（比赛从 archiving 退回
     * finished，archived 已被撤销，冻结失去存在理由）。此时若真有别的未归档
     * 比赛在共用这张表，{@code unfreezeIfUnreferenced} 会拒绝解冻，表就会被
     * 两条路径都放弃 —— 恰好是这个 bug。所以这里不做引用检查，但要打日志。
     */
    @Transactional
    public void unfreeze(Long formId) {
        if (formId == null) {
            return;
        }
        int updated = forms.unfreezeIfFrozen(formId);
        if (updated > 0) {
            log.info("[RegistrationForm] 归档流程回滚，强制解冻报名表 formId={}", formId);
        }
    }

    /**
     * 一表一比赛：校验该表没有被其他**仍在占用**的比赛使用。
     *
     * @param formId        要绑定的报名表
     * @param selfContestId 当前比赛 id（新建时传 null；改比赛时传自己的 id 以排除自身）。
     *                      ⚠️ 保留此参数是为了将来 ContestUpdate 支持改绑 formId 时
     *                      能直接复用；当前生产代码无此路径（updateContest 无 formId
     *                      字段），所以它唯一的真实调用点是 createContest 的 null。
     */
    public void assertNotUsedByOccupyingContest(Long formId, Long selfContestId) {
        if (formId == null) {
            return;
        }
        // 冻结表不能被新比赛引用。
        // 理由：冻结表是某场已归档比赛的历史快照，让新比赛挂上去会得到一个
        // **什么也做不了的比赛** —— 建赛本身放行（归档态不占用），但紧接着
        // 录报名/改表单全部被冻结守卫 400。实测撞过这个坑。
        // 正确做法是用户复制一张新表，而不是复用历史快照表。
        RegistrationForm form = forms.findById(formId).orElse(null);
        if (form != null && Boolean.TRUE.equals(forms.findFrozenFlag(formId))) {
            throw ApiException.badRequest(
                    "该报名表已被归档比赛冻结为历史数据，不能用于新比赛。"
                            + "请先复制该报名表，新建一张副本");
        }
        List<Contest> owners = contests.findByFormIdAndStatusIn(formId, OCCUPYING_STATUSES);
        List<Contest> conflicts = owners.stream()
                .filter(c -> selfContestId == null || !c.getId().equals(selfContestId))
                .toList();
        if (!conflicts.isEmpty()) {
            String who = describe(conflicts);
            throw ApiException.badRequest(
                    "该报名表已被其他比赛使用（" + who + "）。一张报名表同一时间只能被一场比赛使用；"
                            + "如需另建比赛，请先复制该报名表");
        }
    }

    /**
     * 归档守卫：冻结前确认没有**其他未归档比赛**占用这张表（B3）。
     *
     * <p>按当前语义（占用 = {preparing, running, finished, archiving}），
     * 一表一比赛已经在 {@link #assertNotUsedByOccupyingContest} 建赛时就保证了，
     * 所以正常流程下这里永远查不到冲突。但历史数据（V6 之前建的多场比赛共用一张表）
     * 可能违反它，而 DB 唯一索引是 V8 才加的 —— 已存在的数据不会被索引追溯修正。
     * 冻结会把对方一起冻死，所以必须在这里挡住，并把是哪几场指出来。
     *
     * @param archivingContestId 正在归档的比赛 id（自身不算冲突）
     */
    public void assertNoOtherOccupyingContestBeforeFreeze(Long formId, Long archivingContestId) {
        if (formId == null) {
            return;
        }
        List<Contest> others = contests.findOtherOccupyingContests(formId, archivingContestId);
        if (!others.isEmpty()) {
            throw ApiException.conflict(
                    "该报名表仍被其他未归档比赛使用（" + describe(others) + "），归档会冻结这张表"
                            + "并让那些比赛无法再录入报名。请先解除这些比赛与该报名表的关联，"
                            + "或为它们各建一张报名表");
        }
    }

    /** 冲突比赛的可读描述：{@code 7「第一届」(running)、8「第二届」(finished)} */
    public String describe(List<Contest> contests) {
        return contests.stream()
                .map(c -> c.getId() + "「" + c.getName() + "」(" + c.getStatus() + ")")
                .reduce((a, b) -> a + "、" + b)
                .orElse("");
    }

    /**
     * 列出仍在占用该报名表的比赛（{preparing,running,finished,archiving}）。
     *
     * <p>给 deleteForm 用：删表前要确认没有比赛还在读它。口径与
     * {@link #assertNotUsedByOccupyingContest} 完全一致，避免两处漂移。
     */
    public List<Contest> findOccupyingContests(Long formId) {
        if (formId == null) {
            return List.of();
        }
        return contests.findByFormIdAndStatusIn(formId, OCCUPYING_STATUSES);
    }
}
