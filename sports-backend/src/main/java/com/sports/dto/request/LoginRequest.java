package com.sports.dto.request;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginRequest {

    public static final String ENTRY_ADMIN = "ADMIN";
    public static final String ENTRY_UNIT = "UNIT";
    /** 服务器管理员入口 */
    public static final String ENTRY_SERVER = "SERVER";
    /** 地区管理员入口 */
    public static final String ENTRY_REGION = "REGION";
    /** 单位管理员入口 */
    public static final String ENTRY_UNIT_ADMIN = "UNIT_ADMIN";
    /** 单位成员（老师/个人）入口 */
    public static final String ENTRY_MEMBER = "MEMBER";

    @NotBlank(message = "用户名不能为空")
    private String username;

    @NotBlank(message = "密码不能为空")
    private String password;

    /** SaaS 登录入口：SERVER/REGION/UNIT_ADMIN/MEMBER；ADMIN/UNIT 为历史兼容别名；单机构模式忽略 */
    private String entry;

    /** 单位登录时的区组织代码（无上级可空选） */
    private String regionCode;

    /** 单位登录时的单位代码 */
    private String unitCode;

    /** 有上级组织的管理员登录时必填的上级 ID */
    private Long parentId;
}
