#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""前端路由可达性校验：检查已注册路由是否有菜单入口、跳转目标是否存在且角色可达。"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', 'sports-frontend', 'src'))
ROUTER = os.path.join(ROOT, 'router', 'index.js')
LAYOUTS = os.path.join(ROOT, 'layouts')

PUBLIC_ROUTES = {'/loading', '/login', '/setup'}
LAYOUT_ROLE = {
    'ServerLayout.vue': 'SUPER_ADMIN',
    'RegionLayout.vue': 'REGION_ADMIN',
    'UnitLayout.vue': 'UNIT_ADMIN',
    'TeacherLayout.vue': 'TEACHER',
    'ClassTeacherLayout.vue': 'CLASS_TEACHER',
    'StudentLayout.vue': 'STUDENT',
    'RefereeLayout.vue': 'REFEREE',
}


def read(path):
    with open(path, encoding='utf-8') as f:
        return f.read()


def block(src, start, end):
    a = src.index(start)
    b = src.index(end, a)
    return src[a:b]


def collect_routes():
    src = read(ROUTER)
    teacher = block(src, 'const teacherChildren', 'const routes')
    children = re.findall(r"^\s{8}path:\s*'([a-z0-9-]+)'", teacher, re.M)
    routes = {}
    # Teacher / Unit 复用同一组业务子路由
    for c in children:
        routes['/teacher/' + c] = {'TEACHER', 'SUPER_ADMIN'}
        if c not in ('referees', 'help'):
            routes['/unit/' + c] = {'UNIT_ADMIN'}
    routes['/unit/help'] = {'UNIT_ADMIN'}
    for prefix, start, end, role in [
        ('/server', "path: '/server'", '// 地区管理员', {'SUPER_ADMIN'}),
        ('/region', "path: '/region'", '// 单位管理员', {'REGION_ADMIN'}),
        ('/unit', "path: '/unit'", '// Class teacher', {'UNIT_ADMIN'}),
        ('/class-teacher', "path: '/class-teacher'", '// Student routes', {'CLASS_TEACHER'}),
        ('/student', "path: '/student'", '// 裁判工作台', {'STUDENT'}),
        ('/referee', "path: '/referee'", '// 现场大屏', {'REFEREE', 'TEACHER', 'SUPER_ADMIN'}),
    ]:
        b = block(src, start, end)
        for c in set(re.findall(r"panelRoute\('([a-z0-9-]+)'", b)) | set(re.findall(r"(?:^\s+|\{\s*)path:\s*'([a-z0-9-]+)'", b, re.M)):
            routes[prefix + '/' + c] = role
    for p in PUBLIC_ROUTES:
        routes[p] = set()
    routes['/screen'] = {'TEACHER', 'SUPER_ADMIN'}
    return routes


def collect_links():
    """返回 (文件, 角色, 菜单目标集合, 跳转目标集合)。"""
    links = {}
    for name, role in LAYOUT_ROLE.items():
        s = read(os.path.join(LAYOUTS, name))
        menu = set(re.findall(r'index="([^"]+)"', s))
        menu |= set(re.findall(r"path:\s*'([^']+)'", s))
        pushes = set(re.findall(r"router\.push\('([^']+)'\)", s))
        links[name] = (role, {p.split('?')[0] for p in menu}, {p.split('?')[0] for p in pushes})
    for dp, _, fns in os.walk(os.path.join(ROOT, 'views')):
        for fn in fns:
            if not fn.endswith('.vue'):
                continue
            p = os.path.join(dp, fn)
            s = read(p)
            pushes = set(re.findall(r"router\.push\('([^']+)'\)", s))
            if pushes:
                links[os.path.relpath(p, ROOT).replace('\\', '/')] = (None, set(), {t.split('?')[0] for t in pushes})
    return links


def main():
    routes = collect_routes()
    links = collect_links()
    all_menu = set().union(*(v[1] | v[2] for v in links.values()))
    missing = sorted(p for p in routes if p not in all_menu and p not in PUBLIC_ROUTES)
    dead = []
    for src, (role, menu, pushes) in links.items():
        for t in sorted((menu | pushes) - PUBLIC_ROUTES):
            if not t.startswith('/') or t.startswith('/api'):
                continue
            if t not in routes:
                dead.append(f'{src} -> {t}（路由不存在）')
            elif t in menu and role and role not in routes[t]:
                dead.append(f'{src} -> {t}（角色 {role} 无权访问）')
    print(f'路由总数: {len(routes)}, 有效入口/跳转引用: {len(all_menu & set(routes))}')
    if missing:
        print('无链接路由:')
        for p in missing:
            print('  ' + p)
    if dead:
        print('失效/越权跳转:')
        for d in dead:
            print('  ' + d)
    ok = not missing and not dead
    print('PASS' if ok else 'FAIL')
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
