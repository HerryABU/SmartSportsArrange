package com.sports.service.arrange.alloc;

import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.registration.Registration;
import com.sports.entity.result.Result;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;

import java.util.*;

/**
 * 种子名次 / 派遣顺序（2026-10-06 从 {@code ArrangementService} 抽出）。
 *
 * <p>「种子名次」是蛇形款型的<b>排序口径</b>：名次 1 = 最先派遣，
 * 来源为成绩种子（预赛成绩 ∪ 该项目已有有效成绩，取更优）。</p>
 *
 * <p>无成绩者不入表 ⇒ 排序时落最后（等效退回报名序），而不是给一个假的「最快」。</p>
 */
public class SeedRankCalculator {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(SeedRankCalculator.class);

    private final ResultRepository resultRepository;
    private final RegistrationRepository registrationRepository;
    public SeedRankCalculator(ResultRepository resultRepository,
                              RegistrationRepository registrationRepository) {
        this.resultRepository = resultRepository;
        this.registrationRepository = registrationRepository;
    }

    /**
     * 构建「种子名次」：运动员 → 名次（1=最快）。成绩来源：① 晋级者的预赛成绩；② 该项目已有有效成绩；
     * 二者取最优（最小时间）。无成绩者不入表（排序时落最后，等效退回报名序）。
     */
    public Map<Long, Integer> buildSeedRank(Event event, List<Arrangement> qualifierRefs) {
        Map<Long, Double> best = new HashMap<>();
        if (qualifierRefs != null) {
            for (Arrangement q : qualifierRefs) {
                if (q.getAthlete() != null && q.getAthlete().getId() != null && q.getPrelimTimeSeconds() != null) {
                    best.merge(q.getAthlete().getId(), q.getPrelimTimeSeconds(), Math::min);
                }
            }
        }
        try {
            for (Result r : resultRepository.findValidByEventId(event.getId())) {
                if (r.getAthlete() != null && r.getAthlete().getId() != null && r.getTimeSeconds() != null) {
                    best.merge(r.getAthlete().getId(), r.getTimeSeconds(), Math::min);
                }
            }
        } catch (Exception ex) {
            log.warn("种子蛇形读取成绩失败（退回报名序）: {}", ex.getMessage());
        }
        List<Map.Entry<Long, Double>> list = new ArrayList<>(best.entrySet());
        list.sort(Map.Entry.comparingByValue());
        Map<Long, Integer> rank = new HashMap<>();
        int r = 1;
        for (Map.Entry<Long, Double> e : list) rank.put(e.getKey(), r++);
        return rank;
    }

}
