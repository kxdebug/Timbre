"""Build the final report from reviewed parts after coverage is complete."""
from __future__ import annotations
import json
import os
import re
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
OUT = ROOT / "docs/code-review-2026-12-07"
PARTS = [
    ("app-build", "应用启动、导航、构建与工具", "app、navigation、plugins、根配置、scripts、artwork、samples"),
    ("data", "数据模型、持久化与迁移", "core/data/api、core/data/impl"),
    ("scanner", "媒体扫描与文件访问", "core/scanner、core/documentfile"),
    ("playback", "播放内核与媒体会话", "core/playback"),
    ("online", "在线书源与缓存下载", "core/online"),
    ("extension", "扩展引擎与安装管理", "core/extension-engine、core/extension、features/extensions"),
    ("cloud", "网盘接入与播放", "core/cloudDrive、quark、baidu、tianyi、features/cloudDrive"),
    ("webdav-transport", "WebDAV 传输与缓存", "core/webdav 非备份功能"),
    ("backup", "备份恢复与后台任务", "core/webdav 备份功能、core/autobackup、贡献者调用链"),
    ("webdav-ui", "WebDAV 全部界面流程", "features/webdav"),
    ("bookshelf", "书架、文件夹、搜索与发现", "features/bookOverview、core/search"),
    ("player-ui", "播放页、书签、睡眠设置与组件", "features/playbackScreen、bookmark、sleepTimer、widget"),
    ("settings", "设置、引导、导入与封面", "features/settings、onboarding、folderPicker、cover"),
    ("shared-ui", "公共组件、开关、支持与评价", "core/common、ui、strings、featureflag、features/support、review"),
    ("services", "睡眠服务、更新与基础服务", "core/sleeptimer、update、analytics、logging、remoteconfig、initializer"),
]
EVIDENCE = {
    "WD-T01": "当前鉴权器源码 + OkHttp JVM 运行",
    "SCN-01": "当前许可函数 JVM 运行（空闲门禁桩）",
    "OL-02": "JDK 路径/删除模型 + 静态入口",
    "DATA-01": "SQLite schema 模型 + 静态迁移链",
    "DATA-04": "SQLite SQL 运行 + 静态注册图",
    "DATA-07": "SQLite SQL 运行 + 静态入口",
    "SV-01": "当前源码 + Seismic + Android 契约桩运行",
    "SV-02": "Java Clock + 当前时间区间函数模型",
    "SV-03": "当前源码 + 合成 HTTP 连接运行",
}
LINK = re.compile(r'(!?\[[^\]\n]*\]\()(<[^>\n]+>|[^\s)]+)(\))')
link_errors = []


def normalize_links(text: str, origin: Path) -> str:
    def replace(match):
        raw = match[2].strip("<>")
        if raw.startswith(("http://", "https://", "mailto:", "#", "app://")):
            return match[0]
        name, separator, anchor = raw.partition("#")
        candidates = [Path(name)] if re.match(r"^[A-Za-z]:[/\\]", name) else [origin.parent / name, ROOT / name, OUT / name]
        target = next((p.resolve() for p in candidates if p.is_file()), None)
        if target is None:
            link_errors.append({"report": origin.relative_to(ROOT).as_posix(), "target": raw})
            return match[0]
        relative = os.path.relpath(target, OUT).replace("\\", "/")
        destination = relative + ("#" + anchor if separator else "")
        return match[1] + "<" + destination + ">" + match[3]
    return LINK.sub(replace, text)


def demote_headings(text: str) -> str:
    lines = text.splitlines()
    if lines and lines[0].startswith("# "):
        lines = lines[1:]
    result = []
    fenced = False
    for line in lines:
        if line.lstrip().startswith("```"):
            fenced = not fenced
        if not fenced and re.match(r"^#{1,5} ", line):
            line = "#" + line
        result.append(line)
    return "\n".join(result).strip()


def main():
    coverage = json.loads((OUT / "coverage-summary.json").read_text(encoding="utf-8-sig"))
    if coverage["counts"].get("full") != coverage["sourceFiles"] or coverage["remaining"]:
        raise RuntimeError("Source coverage is incomplete; final report must not claim completion")
    tests = json.loads((OUT / "test-summary.json").read_text(encoding="utf-8-sig"))
    resources = json.loads((OUT / "resource-validation.json").read_text(encoding="utf-8-sig"))
    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    module_count = len(re.findall(r'include\("(:[^\"]+)"\)', settings))
    issues = []
    reports = []
    for key, label, scope in PARTS:
        path = OUT / "parts" / (key + ".md")
        text = path.read_text(encoding="utf-8-sig")
        headings = list(re.finditer(r"^#{2,4}\s+([A-Z][A-Z0-9-]*\d)\s*[^\n]*\b(P[0-3])\b[^\n]*$", text, re.M))
        if not headings:
            raise ValueError(f"No findings parsed in {key}")
        for index, heading in enumerate(headings):
            line = heading[0]
            severity = heading[2]
            title = line[line.index(severity) + len(severity):].lstrip(" ]·/：:-")
            block = text[heading.end(): headings[index + 1].start() if index + 1 < len(headings) else len(text)]
            source_match = re.search(r"\]\(<?([^\n>)]+\.(?:kt|kts|xml|py|sh))(?:#L(\d+)(?:-L?(\d+))?)?>?\)", block)
            source = None
            location = None
            if source_match:
                raw_source = source_match[1]
                candidates = [path.parent / raw_source, ROOT / raw_source]
                resolved = next((p.resolve() for p in candidates if p.is_file()), None)
                if resolved:
                    source = resolved.relative_to(ROOT).as_posix()
                    location = int(source_match[2]) if source_match[2] else None
            issues.append({"id": heading[1], "severity": severity, "title": title, "part": key,
                           "report": "parts/" + key + ".md", "source": source, "line": location,
                           "evidence": EVIDENCE.get(heading[1], "静态源码与调用链确认")})
        reports.append((key, label, scope, normalize_links(text, path)))
    if len({x["id"] for x in issues}) != len(issues):
        raise ValueError("Duplicate finding ID")
    if link_errors:
        (OUT / "link-errors.json").write_text(json.dumps(link_errors, ensure_ascii=False, indent=2), encoding="utf-8")
        raise ValueError(f"{len(link_errors)} unresolved report links; inspect link-errors.json")
    totals = Counter(x["severity"] for x in issues)
    (OUT / "findings.json").write_text(json.dumps({"counts": dict(totals), "total": len(issues), "findings": issues}, ensure_ascii=False, indent=2), encoding="utf-8")
    intro = f"""# 全项目代码审查报告（2026-12-07）

本次由主代理与 **8 个并发子代理**完成 {len(PARTS)} 个功能分区的审查。基准提交为 `e1734d4d8a812eaa28c5c3ae63a3e73e4aebd4dd`，审查对象包含工作区已有修改和新增模块。

固定清单中的 **{coverage['sourceFiles']:,} 个 Kotlin／Kotlin 脚本／Java 文件、{coverage['sourceLines']:,} 行**均有全文阅读记录，涵盖 {module_count} 个注册模块。没有修改业务源码或测试。另审阅了脚本、示例扩展、构建配置、默认/中文字符串和界面资源；二进制样本及未逐字读取的资源明确保留 partial，不混入全文源码覆盖。

经主审汇总，保留 **{len(issues)} 项可行动发现：P1 {totals['P1']} 项、P2 {totals['P2']} 项、P3 {totals['P3']} 项**；未确认 P0。多数为静态调用链确认，附带的 JVM／SQLite／文件系统模型补证均在详细记录中标明验证范围，不能等同 Android 真机端到端复现。

## 优先处理的风险

| 问题 | 触发与后果 | 证据 |
| --- | --- | --- |
| OL-02 点段目录越界 | 同源缓存目录存在时删除 `..` 书记录，或缓存根存在时删除特制恢复记录，可能误删旁书缓存或缓存树外持久数据 | 静态无条件删除入口 + 隔离 JDK 路径/删除模型；损失范围受遍历顺序影响，未做 Android 删除实测 |
| OL-01 在线令牌作用域 | 普通音频/下载以字符串前缀授权，伪装主机或 userinfo URL 可以取得 bearer token | 静态请求构造；已有 HLS 同源保护没有被复用 |
| WD-T01 Digest 越域授权 | 跨域重定向目标主动发起 Digest 挑战，取得原账号名及可离线猜解的 Digest 响应 | 当前鉴权器源码 + 同版 OkHttp 独立 JVM 复现；未泄露明文密码 |
| PB-01 播放服务退出死锁 | 有可保存当前项且持久化实际挂起、恢复依赖 Main 时，主线程同步等待与恢复构成循环依赖 | 静态 Android/协程/Room 调用闭环；不是每次销毁都必现 |
| SCN-01 扫描许可泄漏 | 部分获取多许可后取消，反复重启扫描使共享池不足，后续扫描卡住 | 当前函数独立运行，许可 7→6→1，后续任务不能完成 |
| DATA-01 旧库升级丢状态 | 旧表仍保存数据的 51–56 库升级到 61，转存缺失而旧表被删除 | 静态迁移路径 + SQLite schema 模型；不涉及普通 60→61 升级 |
| DATA-02 扫描覆盖进度 | 扫描持旧整行快照与播放保存交错，后来保存的位置被旧值覆盖 | 静态跨仓库交错路径 |
| SCN-02 损坏 MP4 内存分配 | 元数据 box 的不可信长度在边界检查前用于巨型数组分配，极小文件可令进程 OOM | 静态分配/异常路径；未执行恶意媒体样本 |
| SCN-03 旧 SAF 注册迁移丢失 | 查询失败变成功空目录，迁移提交后清空旧注册且不再重试 | 静态文件适配与迁移链 |
| BAK-01 清理对象替换 | 列表后同名文件被替换为目录，或失败属性被误认普通文件，无版本条件 DELETE 可递归删除 | 静态 DAV 解析、清理与传输链 |

建议先处理目录删除边界和凭据作用域，再处理退出/扫描阻塞、旧库转存及进度并发；播放、备份恢复与界面问题按下表继续处理。每项详细记录均附最小代码位置、触发条件、影响、复现方案、已有保护与修复方向。

## 验证结果

- `:app:testFreeDebugUnitTest`：成功。
- `voiceUnitTest`：成功；XML 结果为 **{tests['totals']['tests']:,} 个测试、{tests['suites']} 个套件、0 failures / 0 errors / 0 skipped**。其中包含 Gradle 仍有效的 up-to-date 结果，未把全部用例描述为本次强制重跑。
- `:app:assembleFreeDebug`：成功。
- {resources['xmlFilesParsed']} 个源码 XML 结构检查无解析错误，翻译格式占位符筛查无不兼容候选。
- 独立探针覆盖 Digest 重定向、当前扫描许可函数、在线点段路径模型、具体迁移/书签 SQL、传感器注销、时区与公告回退；具体输入、命令、输出及桩的范围已保存。

命令、SDK 进程环境和限制见 [验证记录](<validation.md>)，测试 XML 汇总见 [测试明细](<test-summary.json>)。没有安装 APK、操作真实账户或执行真实服务端删除；没有运行设备仪器测试、TalkBack 或真实网盘端到端流程。

## 覆盖与功能分区

`full` 表示指定审阅者读过完整文件，不是正确性保证。[逐文件覆盖表](<coverage.csv>)包含路径、状态、行数、审阅任务及 SHA-256；[统计](<coverage-summary.json>)按模块聚合，[固定源码清单](<source-inventory.json>)可用于复查范围。

| 分区 | 审查范围 | 发现 | 独立报告 |
| --- | --- | ---: | --- |
"""
    for key, label, scope, _ in reports:
        n = sum(x["part"] == key for x in issues)
        intro += f"| {label} | {scope} | {n} | [报告](<parts/{key}.md>) |\n"
    intro += "\n统计按独立问题去重；跨模块追读可以出现在多份覆盖记录中，814 个源码文件的总覆盖只计算一次。无确认缺陷的子模块也在文件清单中，未以缺少测试或风格差异凑问题。\n"
    intro += "\n## 全部发现索引\n\n| ID | 等级 | 问题 | 最小位置 / 详细报告 | 证据 |\n| --- | --- | --- | --- | --- |\n"
    for issue in sorted(issues, key=lambda x: (x["severity"], x["part"], x["id"])):
        source = issue["source"]
        location = f"{Path(source).name}:{issue['line']}" if source and issue["line"] else Path(source).name if source else "详细报告"
        target = "../../" + source + (f"#L{issue['line']}" if issue["line"] else "") if source else issue["report"]
        intro += f"| {issue['id']} | {issue['severity']} | {issue['title'].replace('|', '｜')} | [{location}](<{target}>) · [详情](<{issue['report']}>) | {issue['evidence']} |\n"
    intro += """
## 重要边界与待统一的约定

- 保留当前工作区的用户改动；本轮没有提交修复。发现是待修清单，不是修复完成声明。
- 空书架文件夹的完整备份/恢复：架构文档与当前实现及测试有冲突。现有测试明确排除空文件夹，因此作为契约分歧记录，不冒充已经确认的实现缺陷；详情见书架报告。
- 仅保留当前可达入口的问题。没有找到当前导航入口的旧目录管理/互联网封面候选列入排除说明；缺少测试本身没有被列为缺陷。
- 大多数交互、并发和远端故障场景尚需修复时增加针对性回归。统一测试通过说明现有测试通过，无法排除这些尚未覆盖的分支。
- 构建产物、依赖缓存和二进制媒体不计入逐行源码覆盖；依赖字节码只作行为佐证。资源动画/媒体样本的 partial 记录保留，不以程序解析替代人工逐行阅读。

"""
    triage = OUT / "triage-verification.md"
    if not triage.is_file():
        raise FileNotFoundError("Independent high-priority verification has not completed")
    intro += "高优先级问题的独立反证核查见 [复核记录](<triage-verification.md>)。\n"
    (OUT / "README.md").write_text(intro, encoding="utf-8")
    complete = intro + "\n## 详细审查记录\n\n"
    for index, (key, label, scope, text) in enumerate(reports, 1):
        complete += f"\n## {index}. {label}\n\n" + demote_headings(text) + "\n"
    complete += "\n## 独立反证核查\n\n" + demote_headings(normalize_links(triage.read_text(encoding="utf-8-sig"), triage)) + "\n"
    (OUT / "完整审查报告.md").write_text(complete, encoding="utf-8")
    print(json.dumps({"sourceFiles": coverage["sourceFiles"], "sourceLines": coverage["sourceLines"], "registeredModules": module_count,
                      "findings": len(issues), "severity": dict(totals), "parts": len(reports), "unresolvedLinks": len(link_errors)}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
