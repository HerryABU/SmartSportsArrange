# -*- coding: utf-8 -*-
"""生成真实业务规模的测试种子工作簿（纯标准库 OOXML，无第三方依赖）。

规格：
- 3 个年级 × 8 班 = 24 班
- 每班 40 人 = 960 名全名单学生（真实中文姓名、唯一学号）
- 每班 25 人参加运动会 = 600 名参赛运动员（唯一号码布）
- 每班 1-3 人兼项 2 个项目（平均 2 人/班，24 班共 48 人兼项；兼项者 1 径赛 + 1 田赛）
- 其余 23 人报 1 项 → 每班 27 条报名，共 648 条，全部落到个人项目，保证赛程可解
"""
import argparse
import os
import random
import zipfile
from xml.sax.saxutils import escape

GRADES = ["高一年级", "高二年级", "高三年级"]
GRADE_CODES = ["G1", "G2", "G3"]
CLASSES_PER_GRADE = 8
STUDENTS_PER_CLASS = 40
PARTICIPANTS_PER_CLASS = 25
# 每班兼项人数：1-3 之间，8 班平均正好 2 人
MULTI_PER_CLASS = [2, 1, 2, 3, 2, 1, 2, 3]

VENUES = [
    ["场地编码", "场地名称", "类型", "可容纳项目数", "最大并行数", "排序", "启用"],
    ["TRACK", "主跑道", "track", "1", "8", "1", "是"],
    ["FIELD_A", "田赛A区", "field", "6", "4", "2", "是"],
    ["FIELD_B", "田赛B区", "field", "6", "4", "3", "是"],
    ["BALL", "球类区", "other", "4", "2", "4", "是"],
]

EVENTS = [
    ["项目代码", "项目名称", "每组人数", "每批组数", "项目类型", "场地号", "每批所需时间(分)", "性别", "最大报名人数"],
    ["M100", "男子100米", "8", "8", "径赛", "TRACK", "20", "男子组", ""],
    ["W100", "女子100米", "8", "8", "径赛", "TRACK", "20", "女子组", ""],
    ["M200", "男子200米", "8", "8", "径赛", "TRACK", "20", "男子组", ""],
    ["W200", "女子200米", "8", "8", "径赛", "TRACK", "20", "女子组", ""],
    ["M400", "男子400米", "8", "8", "径赛", "TRACK", "25", "男子组", ""],
    ["W400", "女子400米", "8", "8", "径赛", "TRACK", "25", "女子组", ""],
    ["M800", "男子800米", "8", "6", "径赛", "TRACK", "30", "男子组", ""],
    ["W800", "女子800米", "8", "6", "径赛", "TRACK", "30", "女子组", ""],
    ["M1500", "男子1500米", "8", "6", "径赛", "TRACK", "40", "男子组", ""],
    ["W1500", "女子1500米", "8", "6", "径赛", "TRACK", "40", "女子组", ""],
    ["M4X100", "男子4×100米接力", "4", "8", "径赛", "TRACK", "30", "男子组", ""],
    ["W4X100", "女子4×100米接力", "4", "8", "径赛", "TRACK", "30", "女子组", ""],
    ["M_LJ", "男子跳远", "4", "2", "田赛", "FIELD_A", "90", "男子组", ""],
    ["W_LJ", "女子跳远", "4", "2", "田赛", "FIELD_A", "90", "女子组", ""],
    ["M_HJ", "男子跳高", "4", "2", "田赛", "FIELD_B", "90", "男子组", ""],
    ["W_HJ", "女子跳高", "4", "2", "田赛", "FIELD_B", "90", "女子组", ""],
    ["M_SHOT", "男子铅球", "4", "2", "田赛", "FIELD_A", "60", "男子组", ""],
    ["W_SHOT", "女子铅球", "4", "2", "田赛", "FIELD_A", "60", "女子组", ""],
    ["TUG", "拔河", "15", "1", "趣味运动会", "BALL", "300", "混合组", ""],
]

SURNAMES = list("王李张刘陈杨黄赵周吴徐孙马朱胡郭何高林罗郑梁谢宋唐许韩冯邓曹彭曾肖田董袁潘于蒋蔡余杜叶程苏魏吕丁任沈姚卢姜崔钟谭陆汪范金石廖贾夏韦付方白邹孟熊秦邱江尹薛闫段雷侯龙史陶黎贺顾毛郝龚邵万钱严覃武戴莫孔向汤")
GIVEN = [
    "子轩", "雨桐", "浩然", "思远", "嘉怡", "宇航", "梓涵", "一鸣", "欣妍", "俊杰",
    "诗涵", "明哲", "若曦", "晨阳", "语嫣", "博文", "可欣", "天佑", "雅静", "泽宇",
    "梦琪", "慧敏", "志强", "佳宁", "晓峰", "静怡", "文博", "悦然", "家豪", "书瑶",
    "立诚", "知夏", "承泽", "清越", "锦程", "安然", "嘉木", "若溪", "星辰", "慕白",
]

INDIVIDUAL = [e for e in EVENTS[1:] if e[4] in ("径赛", "田赛") and e[0] not in ("M4X100", "W4X100")]
TRACK = [e[0] for e in INDIVIDUAL if e[4] == "径赛"]
FIELD = [e[0] for e in INDIVIDUAL if e[4] == "田赛"]


def _sheet_xml(rows):
    parts = ['<?xml version="1.0" encoding="UTF-8"?>'
             '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>']
    for ri, row in enumerate(rows, 1):
        parts.append(f'<row r="{ri}">')
        for ci, val in enumerate(row):
            cell = chr(ord("A") + ci) + str(ri)
            parts.append(f'<c r="{cell}" t="inlineStr"><is><t>{escape(str(val))}</t></is></c>')
        parts.append("</row>")
    parts.append("</sheetData></worksheet>")
    return "".join(parts).encode("utf-8")


def build(out_path, seed=20270102):
    rng = random.Random(seed)
    grade_rows = [["年级", "序号"]] + [[g, str(i + 1)] for i, g in enumerate(GRADES)]
    class_rows = [["班级名称", "班级编码", "年级", "班主任"]]
    roster_rows = [["年级", "班级", "姓名", "学号", "性别"]]
    signup_rows = [["年级", "班级", "姓名", "学号", "性别", "项目", "组号"]]

    names = set()
    def next_name():
        while True:
            n = rng.choice(SURNAMES) + rng.choice(GIVEN)
            if n not in names:
                names.add(n)
                return n

    bib = 1001  # 参赛运动员唯一号码布
    for gi, (grade, gcode) in enumerate(zip(GRADES, GRADE_CODES)):
        for cls in range(1, CLASSES_PER_GRADE + 1):
            class_name = f"{grade[:2]}{cls}班"
            class_code = f"{gcode}-{cls:02d}"
            class_rows.append([class_name, class_code, grade, f"班主任{gi + 1}-{cls}"])

            students = []
            for seq in range(1, STUDENTS_PER_CLASS + 1):
                sid = f"2026{gi + 1}{cls:02d}{seq:02d}"
                gender = "男" if seq % 2 == 1 else "女"
                students.append({"name": next_name(), "sid": sid, "gender": gender, "seq": seq})
                roster_rows.append([grade, class_name, students[-1]["name"], sid, gender])

            participants = students[:PARTICIPANTS_PER_CLASS]
            multi_count = MULTI_PER_CLASS[cls - 1]
            assert 1 <= multi_count <= 3
            multi_ids = set(rng.sample(range(PARTICIPANTS_PER_CLASS), multi_count))

            male_round = 0
            female_round = 0
            for idx, st in enumerate(participants):
                st["bib"] = str(bib)
                bib += 1
                gender_key = "男子组" if st["gender"] == "男" else "女子组"
                track_pool = [e[0] for e in INDIVIDUAL if e[4] == "径赛" and e[7] == gender_key]
                field_pool = [e[0] for e in INDIVIDUAL if e[4] == "田赛" and e[7] == gender_key]
                if idx in multi_ids:
                    # 兼项 2 项：径赛 + 田赛（可顺延 SEQUENCED，语义真实且可解）
                    items = [track_pool[(male_round + female_round) % len(track_pool)],
                             field_pool[(male_round + female_round) % len(field_pool)]]
                else:
                    round_no = male_round if st["gender"] == "男" else female_round
                    if st["gender"] == "男":
                        male_round += 1
                    else:
                        female_round += 1
                    items = [TRACK[round_no % len(TRACK)] if round_no % 2 == 0
                             else FIELD[round_no % len(FIELD)]]
                for code in items:
                    signup_rows.append([grade, class_name, st["name"], st["sid"],
                                        st["gender"], code, ""])

    sheets = [
        ("年级表", grade_rows),
        ("班级表", class_rows),
        ("全名单表", roster_rows),
        ("场地表", VENUES),
        ("运动项目表", EVENTS),
        ("报名表", signup_rows),
    ]
    content_types = (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
        '<Default Extension="xml" ContentType="application/xml"/>'
        '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
        + "".join(f'<Override PartName="/xl/worksheets/sheet{i}.xml" '
                  'ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
                  for i in range(1, len(sheets) + 1))
        + "</Types>"
    )
    root_rels = (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>'
        "</Relationships>"
    )
    workbook = (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" '
        'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>'
        + "".join(f'<sheet name="{escape(name)}" sheetId="{i}" r:id="rId{i}"/>'
                  for i, (name, _) in enumerate(sheets, 1))
        + "</sheets></workbook>"
    )
    wb_rels = (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        + "".join(f'<Relationship Id="rId{i}" '
                  'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" '
                  f'Target="worksheets/sheet{i}.xml"/>'
                  for i in range(1, len(sheets) + 1))
        + "</Relationships>"
    )
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with zipfile.ZipFile(out_path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", content_types)
        z.writestr("_rels/.rels", root_rels)
        z.writestr("xl/workbook.xml", workbook)
        z.writestr("xl/_rels/workbook.xml.rels", wb_rels)
        for i, (_, rows) in enumerate(sheets, 1):
            z.writestr(f"xl/worksheets/sheet{i}.xml", _sheet_xml(rows))
    return {
        "grades": len(GRADES), "classes": len(class_rows) - 1,
        "roster": len(roster_rows) - 1, "participants": bib - 1001,
        "signups": len(signup_rows) - 1, "multi_athletes": sum(MULTI_PER_CLASS) * len(GRADES),
    }


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=r"C:/Users/QBZ95/Desktop/sports-linux-e2e/seed_real.xlsx")
    a = ap.parse_args()
    print(build(a.out))
