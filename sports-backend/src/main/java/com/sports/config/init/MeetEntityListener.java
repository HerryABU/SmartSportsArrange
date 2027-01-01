package com.sports.config.init;

import com.sports.entity.meet.SportsMeet;
import com.sports.service.meet.MeetScopeService;
import jakarta.persistence.PrePersist;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Configurable;
import org.springframework.stereotype.Component;

import java.lang.reflect.Field;

/**
 * 3.0 届隔离：所有带 {@code meetId} 字段的实体在持久化前自动填充当前届 id。
 *
 * <p>用 JPA EntityListener + Spring {@link ObjectProvider} 桥接（静态持有 BeanFactory），
 * 这样 Excel 导入、批量建班、顺延复制之外的所有 create 路径都自动带届，无需逐个改 Service。
 * 若实体已显式设置 meetId（如顺延复制），则不覆盖。</p>
 */
@Configurable
public class MeetEntityListener {

    private static ObjectProvider<MeetScopeService> scopeProvider;

    @Component
    public static class Injector {
        public Injector(ObjectProvider<MeetScopeService> p) { scopeProvider = p; }
    }

    @PrePersist
    public void prePersist(Object entity) {
        if (scopeProvider == null) return;
        Field f = findField(entity.getClass(), "meetId");
        if (f != null) {
            try {
                f.setAccessible(true);
                if (f.get(entity) != null) return;  // 已显式赋值（顺延复制）则不覆盖
                MeetScopeService scope = scopeProvider.getIfAvailable();
                if (scope == null) return;
                Long meetId = scope.currentMeetId();
                if (meetId != null) f.set(entity, meetId);
            } catch (Exception ignored) {
                // 填充失败不阻断业务写入
            }
            return;
        }
        Field assoc = findField(entity.getClass(), "meet");
        if (assoc == null || !SportsMeet.class.isAssignableFrom(assoc.getType())) return;
        try {
            assoc.setAccessible(true);
            if (assoc.get(entity) != null) return;  // 已显式赋值则不覆盖
            MeetScopeService scope = scopeProvider.getIfAvailable();
            if (scope == null) return;
            SportsMeet meet = scope.currentMeet();
            if (meet != null) assoc.set(entity, meet);
        } catch (Exception ignored) {
            // 填充失败不阻断业务写入
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try { return c.getDeclaredField(name); } catch (NoSuchFieldException ignored) { }
        }
        return null;
    }
}
