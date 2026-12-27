package com.sports.service.meet;

import com.sports.entity.meet.SportsMeet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 3.0 届隔离：统一的「当前届」口径。
 *
 * <p>各业务列表服务通过本服务取当前届 id 并按 meet_id 过滤；无 active 届时回退到最早一届，
 * 保证历史库（数据都在第1届）仍能看到数据。数据不物理删除，切届即切换视图。</p>
 */
@Service
@RequiredArgsConstructor
public class MeetScopeService {

    private final MeetService meetService;

    /** 当前视图届：优先 active 届；无 active 时取最早一届；全空返回 null。 */
    @Transactional(readOnly = true)
    public SportsMeet currentMeet() {
        SportsMeet active = meetService.getActive().orElse(null);
        if (active != null) return active;
        List<SportsMeet> all = meetService.list();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    /** 当前视图届 id：优先 active 届；无 active 时取最早一届；全空返回 null。 */
    @Transactional(readOnly = true)
    public Long currentMeetId() {
        SportsMeet m = currentMeet();
        return m == null ? null : m.getId();
    }

    /** 当前视图届名称（供学生端 / 班主任端展示归属届）。 */
    @Transactional(readOnly = true)
    public java.util.Optional<String> currentMeetName() {
        SportsMeet m = currentMeet();
        return m == null ? java.util.Optional.empty() : java.util.Optional.ofNullable(m.getName());
    }
}
