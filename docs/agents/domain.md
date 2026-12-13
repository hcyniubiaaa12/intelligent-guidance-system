# Domain Docs

How the engineering skills should consume this repo's domain documentation when exploring the codebase.

## Before exploring, read these

- **`总体架构与链路设计.md`** at the repo root: architecture overview, layer principles, module boundaries, deployment notes, and default runtime parameters.
- **`docs/adr/`**: read ADRs that touch the area you're about to work in if present (in this repo, `总体架构与链路设计.md` + `docs/architecture/` fulfill that role).

## This repo (智能导诊系统)

These are load-bearing — read them before touching the area they cover:

- **`总体架构与链路设计.md`** (repo root) — 架构**总册**：分层视图与设计原则、模块职责边界与依赖方向、部署形态、已定参数汇总，外加四条链路的分册清单。四条链路各成一册在 `docs/architecture/`（`链路A/ B/ C/ D-*.md`、`管理端控制台.md`），与总册合起来扮演 `docs/adr/` 的角色。改动涉及链路 A/B/C/D 对齐点、参数或模块边界时，必须同步更新**总册与被改的那一册**。
- **`AGENTS.md`** — 模块依赖方向（单向、禁循环）、中间件白名单、提交与完工校验清单。
- **`.claude/rules/数据库设计.md`** — 表结构、枚举字段规范、逻辑删除与唯一键的坑。
- **`.claude/rules/前端设计方案-患者端.md`** / **`-管理端.md`** — 两端视觉方案各成一份（均已定稿，新页面不得偏离）。**两端各有 §1/§2/§3，引用必须带文件名**。

## File structure

Single-context repo (this one):

```
/
├── AGENTS.md                           ← 全局工程规范与校验清单
├── 总体架构与链路设计.md                  ← 架构总册（本仓库的 docs/adr/ 等价物）
├── docs/architecture/                  ← 分册：链路A/B/C/D-*.md、管理端控制台.md
├── .claude/rules/                      ← 数据库设计.md / 前端设计方案-患者端.md / -管理端.md
├── backend/                            ← Maven 多模块
└── frontend/                           ← Vite 单工程
```

## Use established baseline terminology

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name), follow the naming already established in `总体架构与链路设计.md` and `docs/architecture/`.

## Flag baseline conflicts

If your output contradicts an existing decision in `总体架构与链路设计.md` or a rule in `AGENTS.md`, surface it explicitly rather than silently overriding:

> _Contradicts 链路 B「一份文档 = 一个科室」, but worth reopening because…_
