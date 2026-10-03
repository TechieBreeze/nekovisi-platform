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
 * 很容易忘。所以统一走 {@link #assertWritable}。
 *
 * <p>规则：
 * <ul>
 *   <li>冻结表：任何写操作 → 400</li>
 *   <li>非终态比赛占用的表：不能再被别的比赛占用（一表一比赛）→ 400</li>
 * </ul>
 */
@Service
public class RegistrationFormGuard {

    private static final Logger log = LoggerFactory.getLogger(RegistrationFormGuard.class);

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
        if (form.isFrozen()) {
            throw ApiException.badRequest(
                    "报名表已随比赛归档冻结，不可编辑。如需修改请复制该表新建一张");
        }
        return form;
    }

    /**
     * 冻结报名表（比赛归档时调用）。幂等：已冻结则不重复写 frozen_at。
     */
    @Transactional
    public void freeze(Long formId) {
        if (formId == null) {
            return;
        }
        forms.findById(formId).ifPresent(form -> {
            if (!form.isFrozen()) {
                form.setFrozen(true);
                form.setFrozenAt(LocalDateTime.now());
                forms.save(form);
                log.info("[RegistrationForm] 冻结报名表 formId={} name={}", formId, form.getName());
            }
        });
    }

    /**
     * 解冻报名表（比赛被删除时调用）。
     *
     * <p>只在**没有任何非终态比赛**引用它时才解冻 —— 万一还有别的比赛在用
     * （理论上不该发生，一表一比赛保证了这点，但历史数据可能有残留），
     * 解冻会让仍在使用它的比赛突然可编辑。
     */
    @Transactional
    public void unfreezeIfUnreferenced(Long formId) {
        if (formId == null) {
            return;
        }
        forms.findById(formId).ifPresent(form -> {
            if (!form.isFrozen()) {
                return;
            }
            List<Contest> stillUsed = contests.findByFormIdAndStatusNotIn(
                    formId, List.of("finished", "archived"));
            if (!stillUsed.isEmpty()) {
                log.warn("[RegistrationForm] 暂不解冻 formId={}，仍被 {} 场比赛引用: {}",
                        formId, stillUsed.size(),
                        stillUsed.stream().map(c -> c.getId() + "/" + c.getStatus()).toList());
                return;
            }
            form.setFrozen(false);
            form.setFrozenAt(null);
            forms.save(form);
            log.info("[RegistrationForm] 解冻报名表 formId={} name={}", formId, form.getName());
        });
    }

    /**
     * 一表一比赛：校验该表没有被其他**非终态**比赛占用。
     *
     * <p>归档态的比赛不占用 —— 它的表已经冻结了，源表可以拿去建新比赛。
     *
     * @param formId       要绑定的报名表
     * @param selfContestId 当前比赛 id（新建时传 null；改比赛时传自己的 id 以排除自身）
     */
    public void assertNotUsedByActiveContest(Long formId, Long selfContestId) {
        if (formId == null) {
            return;
        }
        // 冻结表不能被新比赛引用。
        // 理由：冻结表是某场已归档比赛的历史快照，让新比赛挂上去会得到一个
        // **什么也做不了的比赛** —— 建赛本身放行（归档态不占用），但紧接着
        // 录报名/改表单全部被冻结守卫 400。实测撞过这个坑。
        // 正确做法是用户复制一张新表，而不是复用历史快照表。
        RegistrationForm form = forms.findById(formId).orElse(null);
        if (form != null && form.isFrozen()) {
            throw ApiException.badRequest(
                    "该报名表已被归档比赛冻结为历史数据，不能用于新比赛。"
                            + "请先复制该报名表，新建一张副本");
        }
        List<Contest> owners = contests.findByFormIdAndStatusNotIn(
                formId, List.of("finished", "archived"));
        boolean conflict = owners.stream()
                .anyMatch(c -> selfContestId == null || !c.getId().equals(selfContestId));
        if (conflict) {
            String who = owners.stream()
                    .filter(c -> selfContestId == null || !c.getId().equals(selfContestId))
                    .map(c -> c.getId() + "「" + c.getName() + "」")
                    .reduce((a, b) -> a + "、" + b).orElse("");
            throw ApiException.badRequest(
                    "该报名表已被其他比赛使用（" + who + "）。一张报名表同一时间只能被一场比赛使用；"
                            + "如需另建比赛，请先复制该报名表");
        }
    }
}
