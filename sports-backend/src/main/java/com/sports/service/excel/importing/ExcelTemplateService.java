package com.sports.service.excel.importing;

import com.alibaba.excel.EasyExcel;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Excel 模板下载服务：各类导入模板的生成与多表工作簿模板。
 *
 * <p>从 {@code ExcelService} 拆出，模板内容与导入/导出逻辑分离；
 * 静态 {@code buildTemplate / templateNotes / writeMultiWorkbook} 同时被单测用作生产级夹具。</p>
 */
@Service
public class ExcelTemplateService {

    // ==================== 模板下载 ====================

    /** 多表模板的类型别名：一个工作簿内含多张表。 */
    private static final java.util.Set<String> MULTI_WORKBOOK_ALIASES =
            java.util.Set.of("multiworkbook", "multi-workbook", "multisheet", "multi");

    public void getTemplate(String type, HttpServletResponse response) {
        String t = type != null ? type.toLowerCase() : "";
        if (MULTI_WORKBOOK_ALIASES.contains(t)) {
            getMultiWorkbookTemplate(response);
            return;
        }
        TemplateSpec spec = buildTemplate(t);
        setExcelResponse(response, spec.fileName());
        try (OutputStream out = response.getOutputStream()) {
            List<List<String>> sheet = spec.rows();
            List<List<String>> headCols = sheet.get(0).stream().map(List::of).collect(Collectors.toList());
            List<List<String>> dataRows = sheet.size() > 1 ? sheet.subList(1, sheet.size()) : List.of();
            // B14/U19：新增「填写说明」Sheet，说明字段规则（尤其号码布由系统生成，可留空）
            List<List<String>> notes = templateNotes(t);
            try (com.alibaba.excel.ExcelWriter writer = EasyExcel.write(out).build()) {
                com.alibaba.excel.write.metadata.WriteSheet s1 =
                        EasyExcel.writerSheet(0, "数据").head(headCols).build();
                writer.write(dataRows, s1);
                if (!notes.isEmpty()) {
                    com.alibaba.excel.write.metadata.WriteSheet s2 =
                            EasyExcel.writerSheet(1, "填写说明")
                                    .head(List.of(List.of("字段"), List.of("填写说明"))).build();
                    writer.write(notes, s2);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("模板下载失败: " + e.getMessage());
        }
    }

    /**
     * 多表导入模板：<b>一个工作簿内含多张表</b>（年级表 / 班级表 / 全名单表 / 运动项目表 / 报名表 / 成绩表）。
     *
     * <p>Sheet 名与表头都按多表导入的识别口径命名（见 {@code SheetTypeResolver}），
     * 因此管理员照此填写即可一次性导入，无需逐表说明类型。</p>
     */
    public void getMultiWorkbookTemplate(HttpServletResponse response) {
        setExcelResponse(response, "多表导入模板.xlsx");
        try (OutputStream out = response.getOutputStream()) {
            writeMultiWorkbook(out);
        } catch (IOException e) {
            throw new RuntimeException("多表模板下载失败: " + e.getMessage());
        }
    }

    /**
     * 把「多表导入模板」工作簿写进任意输出流 —— <b>下载与单测共用这一份实现</b>。
     *
     * <p>抽出来是刻意的：单测要校验「可视化预览能不能解析这份模板」，
     * 夹具就必须是<b>生产模板本身</b>。此前单测读的是 {@code _trash/} 下一个**手工生成**的
     * 工作簿（依赖一个开发者的私人脚本、且与产品模板的列序已经漂移），
     * 结果既会因清理工作区而整片变红，又只能证明「夹具和自己的解析器一致」，
     * 证明不了「用户下载到的模板能被正确解析」。改成直接调用本方法后，
     * 模板列序一改，单测立刻跟着红 —— 这正是我们要的信号。</p>
     */
    public static void writeMultiWorkbook(OutputStream out) {
        // 成绩表内置（仅表头、不附示例行）：成绩在编排/比赛之后录入，示例行必然因引用不存在的号码/学号而失败；
        // 故只给表头，由用户自行填写。多表导入按「Sheet 名 + 表头」自动识别为 score 类型。
        String[][] sheets = {
                {"grade", "年级表"}, {"class", "班级表"}, {"roster", "全名单表"},
                {"venue", "场地表"}, {"eventsimple", "运动项目表"}, {"event", "项目表（表格2）"},
                {"headcount", "人数统计表"}, {"signup", "报名表"}, {"score", "成绩表"}};
        try (com.alibaba.excel.ExcelWriter writer = EasyExcel.write(out).build()) {
            int idx = 0;
            for (String[] pair : sheets) {
                // 直接复用单表模板的行定义，避免「单表模板」与「多表模板」两份口径漂移
                List<List<String>> rows = buildTemplate(pair[0]).rows();
                List<List<String>> headCols = rows.get(0).stream().map(List::of).collect(Collectors.toList());
                // 成绩表只写表头（避免示例行在「下载即导入」时必然失败）；其余表带示例行
                List<List<String>> dataRows = "score".equals(pair[0]) || rows.size() <= 1
                        ? List.of() : rows.subList(1, rows.size());
                writer.write(dataRows, EasyExcel.writerSheet(idx++, pair[1]).head(headCols).build());
            }
            List<List<String>> notes = new ArrayList<>();
            notes.add(List.of("用法", "本工作簿含多张表：年级表/班级表/全名单表/运动项目表/项目表（表格2）/人数统计表/报名表/成绩表。"
                    + "系统按「Sheet 名 + 表头」自动识别每张表的类型。"));
            notes.add(List.of("顺序", "Sheet 的先后不影响结果：导入按依赖顺序处理（年级→班级→名单→项目→人数统计→报名→成绩）。"));
            notes.add(List.of("人数统计表", "按项目编码插更「每组需要人数 / 上报人数」；项目须先在两张项目表中任一处导入。未填列保留原值，可重复导入修正。"));
            notes.add(List.of("不用的表", "用不到的表请整表删除；空表会被自动跳过，不影响其它表。"));
            notes.add(List.of("重跑", "同一份工作簿可重复导入：已存在的数据会计入「跳过」而不算失败；"
                    + "成绩表支持重复导入修正（同一(项目,运动员)成绩一致则幂等跳过，不一致则更新）。"));
            notes.add(List.of("两张项目表", "「运动项目表」是 7 列精简版；「项目表（表格2）」是完整版"
                    + "（含性别限制/道数/计分规则/校纪录/组次裁判数等）。二选一即可；"
                    + "若两张都留，同一项目代码会被自动去重（重复行计入「跳过(重复)」）。"));
            notes.add(List.of("成绩表", "已内置（仅表头）。在表头下填写成绩行即可："
                    + "项目编码/运动员号码/运动员姓名/成绩/组别/道次/风速/备注。"
                    + "运动员号码可填号码布编号或学号；成绩支持 12.34 / 2:35.67 及 DNF/DNS/DSQ。"));
            writer.write(notes, EasyExcel.writerSheet(idx, "填写说明")
                    .head(List.of(List.of("字段"), List.of("填写说明"))).build());
        } catch (Exception e) {
            // 本方法只往传入的流里写：调用方（HTTP 响应 / 单测的 ByteArrayOutputStream）
            // 负责流本身的异常，这里只把底层失败包成一条能看懂的运行期异常。
            throw new RuntimeException("多表模板生成失败: " + e.getMessage(), e);
        }
    }

    /** 模板规格：文件名 + 行（第 0 行为表头）。包级可见以便单测直接校验模板结构。 */
    public static record TemplateSpec(String fileName, List<List<String>> rows) {
    }

    /**
     * 各类型的模板行定义（<b>唯一来源</b>）：单表下载与多表工作簿模板都从这里取，
     * 保证两种模板的列序/示例永远一致——否则「照多表模板填的」会按单表模板的列序被读错。
     */
    public static TemplateSpec buildTemplate(String t) {
        String fileName;
        List<List<String>> sheet = new ArrayList<>();

        switch (t) {
            case "athlete" -> {
                fileName = "运动员导入模板.xlsx";
                sheet.add(List.of("姓名","性别","年级","班级","学号","号码布编号",
                        "身份证号","出生日期","紧急联系人","紧急联系电话","健康状况","备注"));
                sheet.add(List.of("张三","男","高一年级","高一1班","2024001","010101",
                        "","","张父","13900139000","良好",""));
            }
            case "score" -> {
                fileName = "成绩导入模板.xlsx";
                sheet.add(List.of("项目编码","运动员号码","运动员姓名","成绩","组别","道次","风速","备注"));
                sheet.add(List.of("100M","010101","张三","12.34","1","3","",""));
            }
            case "registration" -> {
                fileName = "报名导入模板.xlsx";
                sheet.add(List.of("项目编码","运动员号码","运动员姓名","年级","班级","团队标识号","备注"));
                sheet.add(List.of("100M","010101","张三","高一年级","高一1班","A组",""));
            }
            case "class" -> {
                fileName = "班级导入模板.xlsx";
                sheet.add(List.of("班级名称","班级编码","年级","班主任"));
                sheet.add(List.of("高一1班","G1-01","高一年级","张老师"));
            }
            case "user" -> {
                fileName = "用户导入模板.xlsx";
                sheet.add(List.of("用户名","密码","姓名","角色","电话"));
                sheet.add(List.of("teacher01","123456","张老师","TEACHER","13800138000"));
            }
            case "eventsimple" -> {
                // 运动项目表（9列精简模板）：项目代码/名称/每组人数/每批组数/项目类型/场地号/每批所需时间/性别/最大报名人数
                // 复用 Event 现有字段；与「表格2」模板互补，面向只需登记基础编排参数的老师
                fileName = "运动项目表导入模板.xlsx";
                sheet.add(List.of("项目代码","项目名称","每组人数","每批组数","项目类型","场地号","每批所需时间(分)","性别","最大报名人数"));
                sheet.add(List.of("100M","100米","1","6","径赛","TRACK","20","男子组",""));
                sheet.add(List.of("4X100M","4×100米接力","4","8","径赛","TRACK","30","男子组",""));
                sheet.add(List.of("TY_LJ","立定跳远","1","4","田赛","FIELD_A","90","女子组",""));
                sheet.add(List.of("TUG","拔河","15","1","趣味运动会","FIELD_B","300","混合组",""));
            }
            case "venue" -> {
                // 场地表：场地编码/场地名称/类型/可容纳项目数/最大并行数/排序/启用
                // 编排引擎以各场地的 parallelMax 作为该场地同一时刻可并行进行的项目数上限（1=串行，n=并行）
                fileName = "场地表导入模板.xlsx";
                sheet.add(List.of("场地编码","场地名称","类型","可容纳项目数","最大并行数","排序","启用"));
                sheet.add(List.of("TRACK","主跑道","径赛","1","8","1","是"));
                sheet.add(List.of("FIELD_A","田赛A区","田赛","6","3","2","是"));
            }
            case "roster" -> {
                // 全名单表（5列）：年级/班级/姓名/学号/性别 —— 运动员主数据
                // 按学号 upsert；班级缺失时按(年级,班级)自动创建
                fileName = "全名单表导入模板.xlsx";
                sheet.add(List.of("年级","班级","姓名","学号","性别"));
                sheet.add(List.of("高一年级","高一1班","张三","2024001","男"));
                sheet.add(List.of("高一年级","高一1班","李四","2024002","女"));
            }
            case "signup" -> {
                // 报名表（7列）：年级/班级/姓名/学号/性别/项目/组号
                // 个人项目严禁填写组号；团体/接力按班级内编 A/B（同一班级同一项目同组号视为一队）
                fileName = "报名表导入模板.xlsx";
                sheet.add(List.of("年级","班级","姓名","学号","性别","项目","组号"));
                sheet.add(List.of("高一年级","高一1班","张三","2024001","男","100米",""));
                sheet.add(List.of("高一年级","高一1班","张三","2024001","男","4×100米接力","A"));
                sheet.add(List.of("高一年级","高一1班","李四","2024002","女","4×100米接力","B"));
            }
            case "grade" -> {
                // 年级表（1~2列）：年级 / 序号 —— 供「把年级/班级拆分为独立表」的工作簿
                fileName = "年级表导入模板.xlsx";
                sheet.add(List.of("年级","序号"));
                sheet.add(List.of("高一年级","1"));
                sheet.add(List.of("高二年级","2"));
                sheet.add(List.of("高三年级","3"));
            }
            case "event" -> {
                // 表格2 折中布局（与 EventService.parseTable2Row 列完全对齐）：
                // A代码/B项目/C是否田径/D道次(田赛0)/E顺序号/F每组次几人/G捆绑字母/H并行数(1=串行,n=并行)/
                // I场地编码/J性别/K年级组/L是否团体/M团体人数/N场地/O最大用时(分)/P间隔(分)/Q组次裁判数量/
                // R抽签(随机道次)/S最大报名人数
                // 并行数=项目内并发人数（径赛=每组人数即道次，田赛=工位数，游泳=泳道数）；
                // 项目绑定场地后受该场地 parallelMax 约束（上限=可用场地/泳道数）
                // 组次裁判数量=每个组次（heat/组/轮）需安排的裁判人数，留空/0=不安排裁判
                // 最大报名人数=全校可报名总人数上限，留空/0=不限人数
                fileName = "项目表导入模板_表格2.xlsx";
                sheet.add(List.of("代码","项目","是否田径","道次","顺序号","每组次几人","捆绑字母","并行数","场地编码",
                        "性别","年级组","是否团体","团体人数","场地","最大用时(分)","间隔(分)","组次裁判数量","抽签(是/否)","最大报名人数"));
                sheet.add(List.of("100M","100米","是","8","1","8","","8","TRACK","男子组","高一年级","否","0","田径场","20","10","2","否",""));
                sheet.add(List.of("4X100M","4×100米接力","是","8","2","4","","8","TRACK","男子组","高一年级","是","4","田径场","30","15","3","否",""));
                sheet.add(List.of("TY_F","跳远(女子)","否","0","3","1","A","1","FIELD_A","女子组","高一年级","否","0","田赛A区","90","10","1","否",""));
                sheet.add(List.of("SWIM_M","50米蛙泳(男子)","是","8","4","4","","4","SWIM","男子组","高一年级","否","0","游泳馆","25","10","2","是",""));
            }
            case "headcount" -> {
                fileName = "人数统计表导入模板.xlsx";
                sheet.add(List.of("项目编码","每组需要人数","上报人数"));
                sheet.add(List.of("100M","8","36"));
                sheet.add(List.of("4X100M","4","12"));
            }
            default -> {
                fileName = "导入模板.xlsx";
                sheet.add(List.of("请指定模板类型"));
            }
        }
        return new TemplateSpec(fileName, sheet);
    }

    /** 各模板的「填写说明」（B14/U19）：解释字段取值与系统自动生成项（纯函数，不依赖服务状态） */
    public static List<List<String>> templateNotes(String type) {
        List<List<String>> notes = new ArrayList<>();
        switch (type == null ? "" : type.toLowerCase()) {
            case "athlete" -> {
                notes.add(List.of("号码布编号", "由系统按「号码簿规则」自动生成，导入时可留空；导出「运动员信息」时会自动回填。"));
                notes.add(List.of("学号", "必填且唯一，用于区分同名运动员。"));
                notes.add(List.of("班级", "须与系统中已创建的班级名称一致。"));
                notes.add(List.of("性别", "填写「男」或「女」。"));
            }
            case "score" -> {
                notes.add(List.of("项目编码", "须与系统中项目编码一致，可从「项目列表/项目表模板」获取。"));
                notes.add(List.of("运动员号码", "填号码布编号；也可填学号（系统按号码/学号匹配运动员）。"));
                notes.add(List.of("成绩", "径赛填秒数(如 12.34)、田赛填米/厘米数；支持 DNS/DNF/DSQ。"));
            }
            case "registration" -> {
                notes.add(List.of("项目编码", "须与系统中项目编码一致。"));
                notes.add(List.of("运动员号码", "填号码布编号或学号。"));
                notes.add(List.of("团队标识号", "仅团体/趣味接力类项目填写（如 A组、B组、C组）。同一运动员在同一项目同一队伍标识下重复填写将自动去重；不填则按普通项目「一人一项一次」去重。"));
            }
            case "class" -> notes.add(List.of("班级编码", "唯一标识；班主任可填姓名，系统按规则匹配登录账号。"));
            case "user" -> notes.add(List.of("角色", "取值：ADMIN/TEACHER/CLASS_TEACHER/STUDENT/REFEREE（REFEREE=裁判，可登录查看本人执裁安排）。"));
            case "event" -> {
                notes.add(List.of("道次", "田赛填 0；径赛填实际道次数。"));
                notes.add(List.of("每组次几人", "每组需要的运动员人数（决定几组几道：组数=ceil(上报人数/本值)）；留空时径赛按道次、田赛按 1 人回退。"));
                notes.add(List.of("并行数", "项目内并发人数（1=串行，n=并行）；绑定场地后受该场地并行上限约束。"));
                notes.add(List.of("捆绑字母", "同字母的田赛项目安排在同一时段并行。"));
                notes.add(List.of("最大报名人数", "选填：全校可报名总人数上限；留空或 0=不限人数。"));
            }
            case "eventsimple" -> {
                notes.add(List.of("项目代码", "唯一编码，如 100M；导入后作为项目主键。"));
                notes.add(List.of("每组人数", "每组需要的运动员人数：个人项目填 1，4×100 填 4，拔河填 15；决定组数/道数，>1 同时标记为团体赛。"));
                notes.add(List.of("每批组数", "同一时刻可并行进行的批次数：1000米6道填6，立定跳远每批4人填4。"));
                notes.add(List.of("项目类型", "取值：径赛 / 田赛 / 趣味运动会 / 球类；用于推断是否占道次与趣味并行。"));
                notes.add(List.of("场地号", "场地编码（与全局场地配置 code 对应），如 TRACK / FIELD_A；绑定独立并发池。"));
                notes.add(List.of("每批所需时间(分)", "一批人同时上场的分钟数，如趣味项目一组5分钟。"));
                notes.add(List.of("性别", "选填：男子组 / 女子组 / 混合组；留空=不限性别。"));
                notes.add(List.of("最大报名人数", "选填：该项目全校可报名总人数上限；留空或 0=不限人数。"));
            }
            case "venue" -> {
                notes.add(List.of("场地编码", "唯一编码，如 TRACK / FIELD_A / SWIM；项目表的「场地号」须与之一致。"));
                notes.add(List.of("场地名称", "展示用名称，如 主跑道 / 田赛A区 / 游泳馆。"));
                notes.add(List.of("类型", "取值：径赛(track) / 田赛(field) / 游泳(pool) / 其它(other)。"));
                notes.add(List.of("可容纳项目数", "冗余展示用，编排以「最大并行数」为准。"));
                notes.add(List.of("最大并行数", "同一时刻可同时进行的项目数（1=串行，n=并行）；项目绑定该场地后，其并发数受此上限约束。"));
                notes.add(List.of("排序", "场地在列表中的展示/出场顺序，可留空（留空按现有数量顺延）。"));
                notes.add(List.of("启用", "填 是 / 否（默认 是）；停用后不参与编排。"));
            }
            case "roster" -> {
                notes.add(List.of("年级", "如 高一年级；用于年级分组与统计。"));
                notes.add(List.of("班级", "班级名称，须与系统中班级名称一致；不存在时按(年级,班级)自动创建。"));
                notes.add(List.of("姓名", "学生姓名，必填。"));
                notes.add(List.of("学号", "必填且唯一，按学号 upsert（已存在则更新，不存在则新建）。"));
                notes.add(List.of("性别", "填 男 / 女。"));
                notes.add(List.of("号码布", "由系统按号码簿规则批量生成，本表无需填写。"));
            }
            case "signup" -> {
                notes.add(List.of("年级/班级/姓名/学号", "用于定位已存在于「全名单表」的运动员，须与全名单一致。"));
                notes.add(List.of("项目", "填项目名称或项目编码（如 100米 / 100M / 4×100米接力），须与运动项目表一致。"));
                notes.add(List.of("组号", "仅团体/接力项目填写（如 A / B）：同一班级同一项目同组号视为同一支队伍；两个 4×100 队分别编 A、B。"));
                notes.add(List.of("个人项目", "个人项目（非团体）严禁填写组号，填了将报错。"));
            }
            case "grade" -> {
                notes.add(List.of("年级", "年级名称，如 高一年级；写入系统「年级管理」，已存在则跳过。"));
                notes.add(List.of("序号", "出场/统计顺序，可留空（留空按现有年级数顺延）。"));
                notes.add(List.of("用途", "配合「班级表」「全名单表」拆分成多个 Sheet 时，先导年级再导班级。"));
            }
            case "headcount" -> {
                notes.add(List.of("项目编码", "须与系统中已有项目编码一致（可先从运动项目表导入项目）。"));
                notes.add(List.of("每组需要人数", "每组需要多少运动员；组数=ceil(上报人数/本值)，并据此决定道次。"));
                notes.add(List.of("上报人数", "班主任从下到上累计的权威人数；覆盖系统按报名累加的统计值。"));
                notes.add(List.of("插更规则", "按项目编码插更：已存在项目只更新填写的列，未填列保留原值；重复导入不会失败。"));
            }
            default -> notes.add(List.of("说明", "请在下载链接中指定模板类型。"));
        }
        return notes;
    }


    private void setExcelResponse(HttpServletResponse response, String fileName) {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        // U11/B13：导出文件名统一带版本号，便于区分多版本产物
        fileName = com.sports.common.util.ExportNaming.withVersion(fileName);
        String encoded = java.net.URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        response.setHeader("Content-Disposition",
                "attachment;filename=" + encoded + ";filename*=UTF-8''" + encoded);
    }
}
